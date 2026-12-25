[CmdletBinding()]
param(
    [Parameter()]
    [string]$ApkPath,

    [Parameter()]
    [switch]$Install,

    [Parameter()]
    [string]$PackageName,

    [Parameter()]
    [string]$LaunchActivity,

    [Parameter()]
    [string]$Serial,

    [Parameter()]
    [string]$EvidenceRoot = 'C:\store\personal-lab\docs\evidence\lantern-release\device-tests',

    [Parameter()]
    [string]$ScenarioPath,

    [Parameter()]
    [switch]$CaptureUi,

    [Parameter()]
    [switch]$UiInventory,

    [Parameter()]
    [ValidateRange(1, 120)]
    [int]$LaunchWaitSeconds = 10
)

# Keep scenario JSON flexible: optional fields (such as action names and indexes) may be omitted.
# -UiInventory produces a metadata-only control map; it does not save screenshots or chat contents.
$ErrorActionPreference = 'Stop'

$script:AdbPath = $null
$script:DeviceSerial = $null
$script:RunFolder = $null
$script:RunId = (Get-Date).ToString('yyyyMMdd-HHmmss')
$script:Results = New-Object System.Collections.Generic.List[object]
$script:Failures = New-Object System.Collections.Generic.List[string]
$script:ScreenWidth = 0
$script:ScreenHeight = 0
$script:DisplayWidth = 0
$script:DisplayHeight = 0
$script:UiViewportWidth = 0
$script:UiViewportHeight = 0
$script:UiViewportBounds = ''
$script:AppLaunchSucceeded = $false
$script:RunIncomplete = $false
$script:FinalizationStage = 'device checks'

function Write-Status {
    param([string]$Message)
    Write-Host ('[{0}] {1}' -f (Get-Date -Format 'HH:mm:ss'), $Message)
}

function Find-Adb {
    $command = Get-Command 'adb.exe' -ErrorAction SilentlyContinue
    if (-not $command) { $command = Get-Command 'adb' -ErrorAction SilentlyContinue }
    if ($command) { return $command.Source }

    $sdkRoots = @()
    if ($env:ANDROID_SDK_ROOT) { $sdkRoots += $env:ANDROID_SDK_ROOT }
    if ($env:ANDROID_HOME) { $sdkRoots += $env:ANDROID_HOME }
    if ($env:LOCALAPPDATA) { $sdkRoots += (Join-Path $env:LOCALAPPDATA 'Android\Sdk') }

    foreach ($root in ($sdkRoots | Select-Object -Unique)) {
        $candidate = Join-Path $root 'platform-tools\adb.exe'
        if (Test-Path -LiteralPath $candidate) { return $candidate }
    }

    throw 'ADB was not found. Install Android SDK Platform-Tools or add adb.exe to PATH.'
}

function Find-Aapt {
    $command = Get-Command 'aapt.exe' -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }

    $sdkRoots = @()
    if ($env:ANDROID_SDK_ROOT) { $sdkRoots += $env:ANDROID_SDK_ROOT }
    if ($env:ANDROID_HOME) { $sdkRoots += $env:ANDROID_HOME }
    if ($env:LOCALAPPDATA) { $sdkRoots += (Join-Path $env:LOCALAPPDATA 'Android\Sdk') }

    $candidates = New-Object System.Collections.Generic.List[string]
    foreach ($root in ($sdkRoots | Select-Object -Unique)) {
        $buildTools = Join-Path $root 'build-tools'
        if (Test-Path -LiteralPath $buildTools) {
            Get-ChildItem -LiteralPath $buildTools -Directory -ErrorAction SilentlyContinue | ForEach-Object {
                $candidate = Join-Path $_.FullName 'aapt.exe'
                if (Test-Path -LiteralPath $candidate) { $candidates.Add($candidate) }
            }
        }
    }
    if ($candidates.Count -gt 0) {
        return ($candidates | Select-Object -Last 1)
    }
    return $null
}

function Invoke-Adb {
    param(
        [Parameter(Mandatory = $true)]
        [string[]]$Arguments,
        [switch]$AllowFailure
    )

    $allArguments = @()
    if ($script:DeviceSerial) {
        $allArguments += @('-s', $script:DeviceSerial)
    }
    $allArguments += $Arguments

    # adb writes successful transfer progress (for example, "1 file pulled")
    # to stderr. PowerShell 7 can promote that native stderr stream to a
    # terminating RemoteException when the caller uses ErrorActionPreference=Stop.
    # Capture both streams in a child scope with native stderr treated as output.
    $outputLines = @(& {
        $ErrorActionPreference = 'Continue'
        if (Get-Variable -Name PSNativeCommandUseErrorActionPreference -ErrorAction SilentlyContinue) {
            $PSNativeCommandUseErrorActionPreference = $false
        }
        & $script:AdbPath @allArguments 2>&1
    })
    $exitCode = $LASTEXITCODE
    $outputText = ($outputLines | ForEach-Object { $_.ToString() }) -join [Environment]::NewLine

    if (($exitCode -ne 0) -and (-not $AllowFailure)) {
        throw ("ADB command failed (exit {0}): adb {1}`n{2}" -f $exitCode, ($Arguments -join ' '), $outputText)
    }
    return $outputText
}
function Add-Result {
    param(
        [string]$Name,
        [ValidateSet('PASS', 'FAIL', 'INFO', 'SKIP')]
        [string]$Status,
        [string]$Details
    )
    $script:Results.Add([pscustomobject]@{
        Time = (Get-Date).ToString('o')
        Test = $Name
        Status = $Status
        Details = $Details
    })
    Write-Status ("{0}: {1} - {2}" -f $Status, $Name, $Details)
    if ($Status -eq 'FAIL') { $script:Failures.Add($Name) }
}

function Get-ApkPackage {
    param([string]$Path)
    $aapt = Find-Aapt
    if (-not $aapt) {
        throw 'Could not identify the APK package automatically because aapt.exe was not found. Install Android SDK Build-Tools or pass -PackageName explicitly.'
    }
    $badging = & $aapt dump badging $Path 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw ("aapt could not read APK metadata: {0}" -f (($badging | Out-String).Trim()))
    }
    $match = [regex]::Match(($badging | Out-String), "(?m)^package:\s+name='([^']+)'")
    if (-not $match.Success) { throw 'Could not find the application ID in aapt output.' }
    return $match.Groups[1].Value
}

function Select-Device {
    $devicesOutput = Invoke-Adb -Arguments @('devices')
    $online = New-Object System.Collections.Generic.List[string]
    foreach ($line in ($devicesOutput -split "`r?`n")) {
        if ($line -match '^([^\s]+)\s+device$') { $online.Add($Matches[1]) }
    }

    if ($Serial) {
        if (-not ($online -contains $Serial)) {
            throw ("Requested device '{0}' is not online. adb devices reported: {1}" -f $Serial, ($online -join ', '))
        }
        $script:DeviceSerial = $Serial
    }
    elseif ($online.Count -eq 1) {
        $script:DeviceSerial = $online[0]
    }
    elseif ($online.Count -eq 0) {
        throw 'No authorised ADB device is online. Connect the phone, enable USB debugging, unlock it and accept the RSA prompt.'
    }
    else {
        throw ("More than one ADB device is online ({0}). Re-run with -Serial DEVICE_SERIAL." -f ($online -join ', '))
    }

    $state = Invoke-Adb -Arguments @('get-state')
    if ($state.Trim() -ne 'device') { throw "ADB device state is not 'device': $state" }
    Add-Result -Name 'ADB connection' -Status 'PASS' -Details ("Connected to {0}" -f $script:DeviceSerial)
}

function Get-ScreenSize {
    $sizeOutput = Invoke-Adb -Arguments @('shell', 'wm', 'size')
    $matches = [regex]::Matches($sizeOutput, '(?m)(?:Physical|Override) size:\s*(\d+)x(\d+)')
    if ($matches.Count -eq 0) { throw "Could not read screen dimensions from: $sizeOutput" }
    $chosen = $matches[$matches.Count - 1]
    $script:DisplayWidth = [int]$chosen.Groups[1].Value
    $script:DisplayHeight = [int]$chosen.Groups[2].Value
    $script:ScreenWidth = $script:DisplayWidth
    $script:ScreenHeight = $script:DisplayHeight
    Add-Result -Name 'Display dimensions' -Status 'INFO' -Details ("{0} x {1} pixels reported by Android; no display or navigation settings changed" -f $script:DisplayWidth, $script:DisplayHeight)
}

function Save-TextFile {
    param([string]$Path, [string]$Content)
    [System.IO.File]::WriteAllText($Path, $Content, (New-Object System.Text.UTF8Encoding($false)))
}

function Get-UiHierarchy {
    param([switch]$Persist)

    $remotePath = "/sdcard/device-test-$($script:RunId)-ui.xml"
    $localPath = Join-Path $script:RunFolder 'current-ui.xml'

    try {
        $dumpResult = Invoke-Adb -Arguments @('shell', 'uiautomator', 'dump', '--compressed', $remotePath) -AllowFailure
        $pullResult = Invoke-Adb -Arguments @('pull', $remotePath, $localPath) -AllowFailure

        if (-not (Test-Path -LiteralPath $localPath -PathType Leaf)) {
            throw ("UI hierarchy capture failed. Device output: {0}; pull output: {1}" -f $dumpResult, $pullResult)
        }

        [xml]$xml = [System.IO.File]::ReadAllText($localPath)

        # UIAutomator bounds use the current logical orientation. wm size may
        # report the panel's natural portrait dimensions while the app is
        # displayed in landscape. Use hierarchy root bounds for touch geometry.
        $rootNode = $xml.SelectSingleNode('/hierarchy/node')
        if (-not $rootNode) { $rootNode = $xml.SelectSingleNode('//node[1]') }
        if ($rootNode) {
            $rootMatch = [regex]::Match($rootNode.GetAttribute('bounds'), '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$')
            if ($rootMatch.Success) {
                $rootLeft = [int]$rootMatch.Groups[1].Value
                $rootTop = [int]$rootMatch.Groups[2].Value
                $rootRight = [int]$rootMatch.Groups[3].Value
                $rootBottom = [int]$rootMatch.Groups[4].Value
                $rootWidth = $rootRight - $rootLeft
                $rootHeight = $rootBottom - $rootTop
                if ($rootWidth -gt 0 -and $rootHeight -gt 0 -and $rootWidth -le 10000 -and $rootHeight -le 10000) {
                    $script:UiViewportWidth = $rootWidth
                    $script:UiViewportHeight = $rootHeight
                    $script:UiViewportBounds = $rootNode.GetAttribute('bounds')
                    $script:ScreenWidth = $rootWidth
                    $script:ScreenHeight = $rootHeight
                }
            }
        }
        if ($Persist) {
            $savedPath = Join-Path $script:RunFolder ("ui-hierarchy-{0}.xml" -f (Get-Date -Format 'HHmmss-fff'))
            Copy-Item -LiteralPath $localPath -Destination $savedPath -Force

            $rows = New-Object System.Collections.Generic.List[string]
            foreach ($node in $xml.SelectNodes('//node')) {
                $rows.Add(("text='{0}' | description='{1}' | id='{2}' | class='{3}' | clickable={4} | scrollable={5} | bounds={6}" -f `
                    $node.GetAttribute('text'), $node.GetAttribute('content-desc'), $node.GetAttribute('resource-id'), `
                    $node.GetAttribute('class'), $node.GetAttribute('clickable'), $node.GetAttribute('scrollable'), $node.GetAttribute('bounds')))
            }
            $textPath = [System.IO.Path]::ChangeExtension($savedPath, '.txt')
            Save-TextFile -Path $textPath -Content ($rows -join [Environment]::NewLine)
        }
        return $xml
    }
    finally {
        # Always remove the temporary device and PC copies, including when adb
        # emits a native stderr record or XML parsing fails. The raw hierarchy
        # can contain private conversation text.
        try {
            $null = Invoke-Adb -Arguments @('shell', 'rm', '-f', $remotePath) -AllowFailure
        }
        catch {
            # Do not hide the original capture/parser error if the device cleanup fails.
        }
        Remove-Item -LiteralPath $localPath -Force -ErrorAction SilentlyContinue
    }
}
function Save-UiInventory {
    # Build a privacy-conscious inventory from the live accessibility hierarchy.
    # The raw XML is held in memory only and Get-UiHierarchy deletes its temporary
    # local copy before returning. No screenshot, chat body, or editable field
    # contents are written to disk.
    $xml = Get-UiHierarchy
    if ($script:UiViewportWidth -gt 0 -and $script:UiViewportHeight -gt 0) {
        Add-Result -Name 'UI coordinate viewport' -Status 'INFO' -Details ("UIAutomator logical bounds are {0} x {1} ({2}); gesture coordinates will use this orientation, not the panel's natural dimensions." -f $script:UiViewportWidth, $script:UiViewportHeight, $script:UiViewportBounds)
    }
    $entries = New-Object System.Collections.Generic.List[object]
    $index = 0

    foreach ($node in $xml.SelectNodes('//node')) {
        $nodePackage = $node.GetAttribute('package')
        if ($nodePackage -ne $PackageName) { continue }

        $clickable = ($node.GetAttribute('clickable') -eq 'true')
        $focusable = ($node.GetAttribute('focusable') -eq 'true')
        $scrollable = ($node.GetAttribute('scrollable') -eq 'true')
        if (-not ($clickable -or $focusable -or $scrollable)) { continue }

        $className = $node.GetAttribute('class')
        $resourceId = $node.GetAttribute('resource-id')
        $rawText = $node.GetAttribute('text')
        $rawDescription = $node.GetAttribute('content-desc')

        # Jetpack Compose commonly exposes semantic controls as android.view.View.
        # Retain short developer-supplied content descriptions on actionable nodes,
        # excluding descriptions that embed server addresses or conversation titles.
        # Never retain EditText contents, ordinary text values, or long descriptions.
        $labelAllowed = ($className -match '(?i)(Button|Switch|CheckBox|RadioButton|ToggleButton|Spinner|SeekBar|RatingBar|CompoundButton)$')
        $descriptionIsDynamic = ($rawDescription -match '(?i)^(connect to|open conversation|delete conversation)\b') -or
            ($rawDescription -match '(?i)https?://|(?:\d{1,3}\.){3}\d{1,3}')
        $descriptionIsSafe = $clickable -and
            ($className -notmatch '(?i)EditText|WebView') -and
            $rawDescription -and
            ($rawDescription.Length -le 96) -and
            ($rawDescription -notmatch '[\r\n]') -and
            (-not $descriptionIsDynamic)

        $safeLabel = $null
        $labelSource = $null
        if ($descriptionIsSafe) {
            $safeLabel = $rawDescription
            $labelSource = 'contentDescription'
        }
        elseif ($labelAllowed -and $rawText -and $rawText.Length -le 48 -and $rawText -notmatch '[\r\n]') {
            $safeLabel = $rawText
            $labelSource = 'text'
        }

        $index++
        $entries.Add([pscustomobject]@{
            index = $index
            class = $className
            resourceId = $resourceId
            clickable = $clickable
            focusable = $focusable
            scrollable = $scrollable
            enabled = ($node.GetAttribute('enabled') -eq 'true')
            bounds = $node.GetAttribute('bounds')
            label = $safeLabel
            labelSource = $labelSource
            labelOmitted = [bool](-not $safeLabel -and ($rawText -or $rawDescription))
            textPresent = [bool]$rawText
            textLength = $rawText.Length
            contentDescriptionPresent = [bool]$rawDescription
            contentDescriptionLength = $rawDescription.Length
        })
    }

    $inventory = [pscustomobject]@{
        schemaVersion = 1
        runId = $script:RunId
        capturedAt = (Get-Date).ToString('o')
        deviceSerial = $script:DeviceSerial
        packageName = $PackageName
        screenWidth = $script:ScreenWidth
        screenHeight = $script:ScreenHeight
        displayWidth = $script:DisplayWidth
        displayHeight = $script:DisplayHeight
        coordinateViewportWidth = $script:ScreenWidth
        coordinateViewportHeight = $script:ScreenHeight
        coordinateViewportBounds = $script:UiViewportBounds
        privacy = 'No screenshot or raw UI XML saved. Editable text and ordinary TextView/WebView/Compose text values omitted. Short content descriptions retained only on actionable nodes after excluding server addresses and conversation titles.'
        interactiveElementCount = $entries.Count
        elements = $entries.ToArray()
    }

    $jsonPath = Join-Path $script:RunFolder 'ui-inventory.json'
    $json = $inventory | ConvertTo-Json -Depth 8
    Save-TextFile -Path $jsonPath -Content $json

    $lines = New-Object System.Collections.Generic.List[string]
    $lines.Add('PRIVACY-CONSCIOUS ANDROID UI INVENTORY')
    $lines.Add(('Run: {0}' -f $script:RunId))
    $lines.Add(('Device: {0}' -f $script:DeviceSerial))
    $lines.Add(('Package: {0}' -f $PackageName))
    $lines.Add(('Display reported by Android: {0} x {1}' -f $script:DisplayWidth, $script:DisplayHeight))
    $lines.Add(('UI coordinate viewport: {0} x {1} (root bounds {2})' -f $script:ScreenWidth, $script:ScreenHeight, $script:UiViewportBounds))
    $lines.Add(('Interactive/focusable/scrollable nodes: {0}' -f $entries.Count))
    $lines.Add('No screenshot or raw XML saved. Editable and ordinary message text values omitted.')
    $lines.Add('')
    foreach ($entry in $entries) {
        $labelText = if ($entry.label) { "label='$($entry.label)' ($($entry.labelSource))" } else { 'label=(not retained)' }
        $resourceText = if ($entry.resourceId) { $entry.resourceId } else { '(no resource-id)' }
        $lines.Add(('#{0} | {1} | {2} | clickable={3} focusable={4} scrollable={5} enabled={6} | {7} | bounds={8}' -f `
            $entry.index, $entry.class, $resourceText, $entry.clickable, $entry.focusable, $entry.scrollable, $entry.enabled, $labelText, $entry.bounds))
    }
    $txtPath = Join-Path $script:RunFolder 'ui-inventory.txt'
    Save-TextFile -Path $txtPath -Content ($lines.ToArray() -join [Environment]::NewLine)

    Add-Result -Name 'Privacy-conscious UI inventory' -Status 'PASS' -Details ("Recorded {0} interactive/focusable/scrollable nodes; no screenshot, raw hierarchy or chat body saved." -f $entries.Count)
    Write-Status ("UI inventory saved: {0}" -f $txtPath)
}

function Save-Screenshot {
    $remotePath = "/sdcard/device-test-$($script:RunId)-screen.png"
    $localPath = Join-Path $script:RunFolder ("screen-{0}.png" -f (Get-Date -Format 'HHmmss-fff'))
    Invoke-Adb -Arguments @('shell', 'screencap', '-p', $remotePath) | Out-Null
    Invoke-Adb -Arguments @('pull', $remotePath, $localPath) | Out-Null
    Invoke-Adb -Arguments @('shell', 'rm', '-f', $remotePath) -AllowFailure | Out-Null
    return $localPath
}

function Get-ClickableBounds {
    param(
        [xml]$Xml,
        [string]$By,
        [string]$Value,
        [int]$Index = -1
    )

    $attribute = switch ($By) {
        'text' { 'text' }
        'contentDescription' { 'content-desc' }
        'resourceId' { 'resource-id' }
        default { throw "Unsupported selector type '$By'. Use text, contentDescription or resourceId." }
    }

    # Compose may expose the same labelled action on a semantic child and its
    # clickable parent. Resolve every match to its nearest clickable ancestor,
    # then collapse matches that point to the same clickable bounds. Distinct
    # buttons with the same label remain ambiguous and require an explicit index.
    $targets = New-Object System.Collections.Generic.List[object]
    $targetKeys = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::OrdinalIgnoreCase)
    $matchedNodes = 0
    $nonClickableMatches = 0

    foreach ($node in $Xml.SelectNodes('//node')) {
        if (-not [string]::Equals($node.GetAttribute($attribute), $Value, [StringComparison]::OrdinalIgnoreCase)) {
            continue
        }
        $matchedNodes++

        $clickNode = $node
        while ($clickNode -and ($clickNode.NodeType -eq [System.Xml.XmlNodeType]::Element) -and ($clickNode.GetAttribute('clickable') -ne 'true')) {
            $clickNode = $clickNode.ParentNode
        }
        if (-not $clickNode -or $clickNode.NodeType -ne [System.Xml.XmlNodeType]::Element) {
            $nonClickableMatches++
            continue
        }

        $boundsText = $clickNode.GetAttribute('bounds')
        $bounds = [regex]::Match($boundsText, '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]
        if (-not $bounds.Success) {
            throw "Matched UI element '$Value' resolved to a clickable node with invalid bounds '$boundsText'."
        }

        $resourceId = $clickNode.GetAttribute('resource-id')
        $className = $clickNode.GetAttribute('class')
        $targetKey = '{0}|{1}|{2}' -f $boundsText, $className, $resourceId
        if ($targetKeys.Add($targetKey)) {
            $targets.Add([pscustomobject]@{
                ClickNode = $clickNode
                Bounds = $bounds
                BoundsText = $boundsText
                Class = $className
                ResourceId = $resourceId
            })
        }
    }

    if ($matchedNodes -eq 0) { throw "No UI element matched $By='$Value'." }
    if ($targets.Count -eq 0) {
        throw "Selector $By='$Value' matched $matchedNodes node(s), but none resolved to a clickable control. Refusing to guess a coordinate."
    }
    if (($targets.Count -gt 1) -and ($Index -lt 0)) {
        throw ("Selector {0}='{1}' matched {2} distinct clickable targets ({3} hierarchy node matches). Add an explicit zero-based 'index' to the scenario step." -f $By, $Value, $targets.Count, $matchedNodes)
    }
    if ($Index -ge 0) {
        if ($Index -ge $targets.Count) { throw "Selector index $Index is out of range; matched $($targets.Count) distinct clickable targets." }
        $target = $targets[$Index]
    }
    else {
        $target = $targets[0]
    }

    $bounds = $target.Bounds
    $x1 = [int]$bounds.Groups[1].Value
    $y1 = [int]$bounds.Groups[2].Value
    $x2 = [int]$bounds.Groups[3].Value
    $y2 = [int]$bounds.Groups[4].Value
    return [pscustomobject]@{
        X = [int](($x1 + $x2) / 2)
        Y = [int](($y1 + $y2) / 2)
        Bounds = $target.BoundsText
        MatchedNodes = $matchedNodes
        DistinctTargets = $targets.Count
        TargetClass = $target.Class
        TargetResourceId = $target.ResourceId
    }
}

function Invoke-Scenario {
    param([string]$Path)
    if (-not (Test-Path -LiteralPath $Path)) { throw "Scenario file not found: $Path" }

    $scenario = Get-Content -LiteralPath $Path -Raw | ConvertFrom-Json
    if ($null -eq $scenario.PSObject.Properties['actions']) { throw 'Scenario JSON must contain an actions array.' }
    if ($scenario.actions -isnot [System.Array]) { throw 'Scenario actions must be a JSON array.' }
    if ($scenario.actions.Count -eq 0) {
        Add-Result -Name 'Interactive scenario' -Status 'SKIP' -Details 'Scenario contains no actions; no taps, swipes or keys were sent.'
        return
    }

    $requiresSwipe = @($scenario.actions | Where-Object { $_.type -eq 'swipe' }).Count -gt 0
    if ($requiresSwipe) {
        $null = Get-UiHierarchy
        if ($script:UiViewportWidth -le 0 -or $script:UiViewportHeight -le 0) {
            throw 'Could not determine the UIAutomator coordinate viewport. Refusing to send a swipe using unverified display dimensions.'
        }
        Add-Result -Name 'Gesture coordinate viewport' -Status 'INFO' -Details ("Using UIAutomator logical viewport {0} x {1} ({2}) for swipe geometry." -f $script:UiViewportWidth, $script:UiViewportHeight, $script:UiViewportBounds)
    }

    $stepNumber = 0
    foreach ($action in $scenario.actions) {
        $stepNumber++
        $name = $action.name
        if (-not $name) { $name = "Step $stepNumber ($($action.type))" }
        try {
            switch ($action.type) {
                'tap' {
                    if (-not $action.by -or -not $action.value) { throw 'tap requires by and value.' }
                    $xml = Get-UiHierarchy
                    $index = -1
                    if ($null -ne $action.index) { $index = [int]$action.index }
                    $target = Get-ClickableBounds -Xml $xml -By $action.by -Value ([string]$action.value) -Index $index
                    Invoke-Adb -Arguments @('shell', 'input', 'tap', [string]$target.X, [string]$target.Y) | Out-Null
                    Start-Sleep -Milliseconds 900
                    Add-Result -Name $name -Status 'PASS' -Details ("Tapped {0}='{1}' at {2},{3}; matched bounds {4}; collapsed {5} hierarchy node match(es) to {6} distinct clickable target(s)." -f $action.by, $action.value, $target.X, $target.Y, $target.Bounds, $target.MatchedNodes, $target.DistinctTargets)
                }
                'swipe' {
                    $direction = ([string]$action.direction).ToLowerInvariant()
                    $duration = 450
                    if ($null -ne $action.durationMs) { $duration = [int]$action.durationMs }
                    if ($duration -lt 100 -or $duration -gt 3000) { throw 'swipe durationMs must be between 100 and 3000.' }
                    $cx = [int]($script:ScreenWidth * 0.50)
                    $cy = [int]($script:ScreenHeight * 0.50)
                    switch ($direction) {
                        'up'    { $x1 = $cx; $y1 = [int]($script:ScreenHeight * 0.78); $x2 = $cx; $y2 = [int]($script:ScreenHeight * 0.25) }
                        'down'  { $x1 = $cx; $y1 = [int]($script:ScreenHeight * 0.25); $x2 = $cx; $y2 = [int]($script:ScreenHeight * 0.78) }
                        'left'  { $x1 = [int]($script:ScreenWidth * 0.82); $y1 = $cy; $x2 = [int]($script:ScreenWidth * 0.18); $y2 = $cy }
                        'right' { $x1 = [int]($script:ScreenWidth * 0.18); $y1 = $cy; $x2 = [int]($script:ScreenWidth * 0.82); $y2 = $cy }
                        default { throw "Unsupported swipe direction '$direction'. Use up, down, left or right." }
                    }
                    Invoke-Adb -Arguments @('shell', 'input', 'swipe', [string]$x1, [string]$y1, [string]$x2, [string]$y2, [string]$duration) | Out-Null
                    Start-Sleep -Milliseconds 900
                    Add-Result -Name $name -Status 'PASS' -Details ("Swiped {0} across the app area ({1},{2} to {3},{4}); duration {5} ms" -f $direction, $x1, $y1, $x2, $y2, $duration)
                }
                'key' {
                    $keyName = ([string]$action.key).ToUpperInvariant()
                    $keyCodes = @{
                        'BACK' = '4'; 'HOME' = '3'; 'RECENTS' = '187'; 'ENTER' = '66'; 'TAB' = '61';
                        'ESCAPE' = '111'; 'DPAD_UP' = '19'; 'DPAD_DOWN' = '20'; 'DPAD_LEFT' = '21'; 'DPAD_RIGHT' = '22'
                    }
                    if (-not $keyCodes.ContainsKey($keyName)) { throw "Unsupported key '$keyName'. Allowed: BACK, HOME, RECENTS, ENTER, TAB, ESCAPE, DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT." }
                    Invoke-Adb -Arguments @('shell', 'input', 'keyevent', $keyCodes[$keyName]) | Out-Null
                    Start-Sleep -Milliseconds 700
                    Add-Result -Name $name -Status 'PASS' -Details ("Sent Android key event {0} ({1})" -f $keyName, $keyCodes[$keyName])
                }
                'wait' {
                    $seconds = [int]$action.seconds
                    if ($seconds -lt 1 -or $seconds -gt 60) { throw 'wait seconds must be between 1 and 60.' }
                    Start-Sleep -Seconds $seconds
                    Add-Result -Name $name -Status 'PASS' -Details ("Waited {0} seconds" -f $seconds)
                }
                'assertVisible' {
                    if (-not $action.by -or -not $action.value) { throw 'assertVisible requires by and value.' }
                    $xml = Get-UiHierarchy
                    $attribute = switch ($action.by) {
                        'text' { 'text' }
                        'contentDescription' { 'content-desc' }
                        'resourceId' { 'resource-id' }
                        default { throw "Unsupported selector type '$($action.by)'." }
                    }
                    $matches = @($xml.SelectNodes('//node') | Where-Object { [string]::Equals($_.GetAttribute($attribute), [string]$action.value, [StringComparison]::OrdinalIgnoreCase) })
                    if ($matches.Count -eq 0) { throw "Expected visible element $($action.by)='$($action.value)' was not found." }
                    Add-Result -Name $name -Status 'PASS' -Details ("Found visible {0}='{1}' ({2} match(es))" -f $action.by, $action.value, $matches.Count)
                }
                default { throw "Unknown action type '$($action.type)'. Supported: tap, swipe, key, wait, assertVisible." }
            }
            if ($CaptureUi) {
                $null = Get-UiHierarchy -Persist
                $screenshotPath = Save-Screenshot
                Add-Result -Name ("$name UI evidence") -Status 'INFO' -Details ("Saved hierarchy and screenshot: {0}" -f (Split-Path -Leaf $screenshotPath))
            }
        }
        catch {
            Add-Result -Name $name -Status 'FAIL' -Details $_.Exception.Message
            throw
        }
    }
}

function Save-DeviceDiagnostics {
    $details = New-Object System.Collections.Generic.List[string]
    $queries = @(
        @{ Name = 'manufacturer'; Args = @('shell', 'getprop', 'ro.product.manufacturer') },
        @{ Name = 'model'; Args = @('shell', 'getprop', 'ro.product.model') },
        @{ Name = 'device'; Args = @('shell', 'getprop', 'ro.product.device') },
        @{ Name = 'android_release'; Args = @('shell', 'getprop', 'ro.build.version.release') },
        @{ Name = 'android_sdk'; Args = @('shell', 'getprop', 'ro.build.version.sdk') },
        @{ Name = 'build_fingerprint'; Args = @('shell', 'getprop', 'ro.build.fingerprint') },
        @{ Name = 'display_size'; Args = @('shell', 'wm', 'size') },
        @{ Name = 'display_density'; Args = @('shell', 'wm', 'density') },
        @{ Name = 'accessibility_enabled'; Args = @('shell', 'settings', 'get', 'secure', 'accessibility_enabled') },
        @{ Name = 'enabled_accessibility_services'; Args = @('shell', 'settings', 'get', 'secure', 'enabled_accessibility_services') },
        @{ Name = 'navigation_mode_setting'; Args = @('shell', 'settings', 'get', 'secure', 'navigation_mode') }
    )
    foreach ($query in $queries) {
        $value = Invoke-Adb -Arguments $query.Args -AllowFailure
        $details.Add(("{0}: {1}" -f $query.Name, $value.Trim()))
    }
    Save-TextFile -Path (Join-Path $script:RunFolder 'device-info.txt') -Content ($details -join [Environment]::NewLine)

    $packageDump = Invoke-Adb -Arguments @('shell', 'dumpsys', 'package', $PackageName) -AllowFailure
    Save-TextFile -Path (Join-Path $script:RunFolder 'package-info.txt') -Content $packageDump

    $activityDump = Invoke-Adb -Arguments @('shell', 'dumpsys', 'activity', 'activities') -AllowFailure
    Save-TextFile -Path (Join-Path $script:RunFolder 'activity-info.txt') -Content $activityDump
}

function Save-LogcatEvidence {
    $logcat = Invoke-Adb -Arguments @('logcat', '-d', '-v', 'threadtime') -AllowFailure
    $allLines = @($logcat -split "`r?`n")
    $marker = "*DEVICE_TEST_RUN*BEGIN $($script:RunId)*"
    $start = -1
    for ($i = 0; $i -lt $allLines.Count; $i++) {
        if ($allLines[$i] -like $marker) { $start = $i; break }
    }
    if ($start -lt 0) {
        Save-TextFile -Path (Join-Path $script:RunFolder 'crash-log-extract.txt') -Content 'The run marker was not found in logcat, so a reliable post-run-only crash scan could not be performed.'
        Add-Result -Name 'Crash/ANR log scan' -Status 'INFO' -Details 'Could not delimit this run in logcat; no historical logs were scanned to avoid false positives.'
        return
    }
    $relevant = @($allLines | Select-Object -Skip $start)

    $crashPattern = 'FATAL EXCEPTION|ANR in|Fatal signal|am_crash|Force finishing activity|Process:\s+' + [regex]::Escape($PackageName)
    $crashIndexes = New-Object System.Collections.Generic.List[int]
    for ($i = 0; $i -lt $relevant.Count; $i++) {
        if ($relevant[$i] -match $crashPattern) { $crashIndexes.Add($i) }
    }

    $selected = New-Object System.Collections.Generic.SortedSet[int]
    foreach ($index in $crashIndexes) {
        $from = [Math]::Max(0, $index - 2)
        $to = [Math]::Min($relevant.Count - 1, $index + 35)
        for ($j = $from; $j -le $to; $j++) { [void]$selected.Add($j) }
    }
    $crashLines = New-Object System.Collections.Generic.List[string]
    foreach ($index in $selected) { $crashLines.Add($relevant[$index]) }

    Save-TextFile -Path (Join-Path $script:RunFolder 'crash-log-extract.txt') -Content ($crashLines -join [Environment]::NewLine)
    if ($crashIndexes.Count -gt 0) {
        Add-Result -Name 'Crash/ANR log scan' -Status 'FAIL' -Details ("Found {0} crash/ANR indicator(s). See crash-log-extract.txt" -f $crashIndexes.Count)
    }
    else {
        Add-Result -Name 'Crash/ANR log scan' -Status 'PASS' -Details 'No recognised crash or ANR signatures found after the run marker. This is not proof of zero defects.'
    }
}

try {
    if ($Install -and -not $ApkPath) { throw '-Install requires -ApkPath.' }
    if ($UiInventory -and $CaptureUi) { throw '-UiInventory and -CaptureUi cannot be combined. Use the privacy-conscious inventory alone, or explicitly choose full UI capture in a separate run.' }
    if ($UiInventory -and $ScenarioPath) { throw '-UiInventory is discovery-only and cannot be combined with -ScenarioPath. No touches or keys will be sent during inventory mode.' }
    if ($ApkPath) {
        if (-not (Test-Path -LiteralPath $ApkPath -PathType Leaf)) { throw "APK file not found: $ApkPath" }
        $ApkPath = (Resolve-Path -LiteralPath $ApkPath).Path
        if (-not $PackageName) { $PackageName = Get-ApkPackage -Path $ApkPath }
    }
    if (-not $PackageName) { $PackageName = 'com.localchat.app' }
    if ($PackageName -notmatch '^[A-Za-z0-9_]+(\.[A-Za-z0-9_]+)+$') { throw "PackageName does not look like a valid Android application ID: $PackageName" }

    $script:AdbPath = Find-Adb
    Select-Device

    $safePackage = $PackageName -replace '[^A-Za-z0-9._-]', '_'
    $safeSerial = $script:DeviceSerial -replace '[^A-Za-z0-9._-]', '_'
    $script:RunFolder = Join-Path $EvidenceRoot ("{0}-{1}-{2}" -f $script:RunId, $safePackage, $safeSerial)
    New-Item -ItemType Directory -Path $script:RunFolder -Force | Out-Null

    Save-DeviceDiagnostics
    Get-ScreenSize

    if ($Install) {
        Write-Status "Installing $ApkPath as an in-place update (no uninstall and no data clear)."
        $installOutput = Invoke-Adb -Arguments @('install', '-r', '-t', $ApkPath)
        Save-TextFile -Path (Join-Path $script:RunFolder 'install-output.txt') -Content $installOutput
        if ($installOutput -notmatch '(?m)^Success\s*$') { throw "ADB did not report a successful install: $installOutput" }
        Add-Result -Name 'APK installation' -Status 'PASS' -Details 'Installed with adb install -r -t; existing app data was not intentionally cleared.'
    }
    elseif ($ApkPath) {
        Add-Result -Name 'APK installation' -Status 'SKIP' -Details 'No -Install switch supplied. APK package identity was read, but the installed app was left untouched.'
    }
    else {
        Add-Result -Name 'APK installation' -Status 'SKIP' -Details 'No APK supplied; testing the already-installed package.'
    }

    $installedPath = Invoke-Adb -Arguments @('shell', 'pm', 'path', $PackageName) -AllowFailure
    if ($installedPath -notmatch 'package:') {
        throw "Package '$PackageName' is not installed on $($script:DeviceSerial). Supply -ApkPath -Install, or install it manually first."
    }
    Add-Result -Name 'Installed package check' -Status 'PASS' -Details ("{0}: {1}" -f $PackageName, (($installedPath -split "`r?`n") -join '; '))

    # Identify whether Android classifies the already-installed package as a
    # system package. An updated system app may have its active APK under
    # /data/app while still retaining its system-app classification.
    $systemPackageOutput = Invoke-Adb -Arguments @('shell', 'pm', 'list', 'packages', '-s', $PackageName) -AllowFailure
    $thirdPartyPackageOutput = Invoke-Adb -Arguments @('shell', 'pm', 'list', 'packages', '-3', $PackageName) -AllowFailure
    $originText = @(
        'Package: ' + $PackageName,
        'Active APK path:',
        $installedPath,
        'System-package query:',
        $systemPackageOutput,
        'Third-party-package query:',
        $thirdPartyPackageOutput,
        'Note: an updated system app can have its active APK stored under /data/app.'
    ) -join [Environment]::NewLine
    Save-TextFile -Path (Join-Path $script:RunFolder 'package-origin.txt') -Content $originText
    if ($systemPackageOutput -match ('(?m)^package:' + [regex]::Escape($PackageName) + '$')) {
        Add-Result -Name 'Installed package classification' -Status 'INFO' -Details 'Android lists this package as a system package. Its active APK path may nevertheless be under /data/app if it has received an update.'
    }
    elseif ($thirdPartyPackageOutput -match ('(?m)^package:' + [regex]::Escape($PackageName) + '$')) {
        Add-Result -Name 'Installed package classification' -Status 'INFO' -Details 'Android lists this package as a third-party package; package-origin.txt contains the raw Package Manager output.'
    }
    else {
        Add-Result -Name 'Installed package classification' -Status 'INFO' -Details 'Package Manager did not classify the package using the standard system/third-party lists; see package-origin.txt and package-info.txt.'
    }

    Invoke-Adb -Arguments @('shell', 'log', '-t', 'DEVICE_TEST_RUN', "BEGIN $($script:RunId)") -AllowFailure | Out-Null

    # Do not assume the package has a conventional launcher activity. Resolve
    # the actual MAIN/LAUNCHER component first, and preserve the diagnostic
    # output if the package has no launcher entry point.
    $launchComponent = $null
    $resolutionOutput = $null
    if ($LaunchActivity) {
        if ($LaunchActivity.Contains('/')) {
            $launchComponent = $LaunchActivity
        }
        elseif ($LaunchActivity.StartsWith('.')) {
            $launchComponent = "$PackageName/$LaunchActivity"
        }
        else {
            $launchComponent = "$PackageName/$LaunchActivity"
        }
        Add-Result -Name 'Launcher activity resolution' -Status 'INFO' -Details ("Using explicitly supplied component: {0}" -f $launchComponent)
    }
    else {
        $resolutionOutput = Invoke-Adb -Arguments @(
            'shell', 'cmd', 'package', 'resolve-activity', '--brief',
            '-a', 'android.intent.action.MAIN',
            '-c', 'android.intent.category.LAUNCHER',
            $PackageName
        ) -AllowFailure
        Save-TextFile -Path (Join-Path $script:RunFolder 'launcher-resolution.txt') -Content $resolutionOutput
        $componentMatch = [regex]::Match($resolutionOutput, '(?m)^\s*([A-Za-z0-9_.$]+/[A-Za-z0-9_.$]+)\s*$')
        if ($componentMatch.Success) {
            $launchComponent = $componentMatch.Groups[1].Value.Trim()
            Add-Result -Name 'Launcher activity resolution' -Status 'PASS' -Details ("Package Manager resolved {0}" -f $launchComponent)
        }
        else {
            Add-Result -Name 'Launcher activity resolution' -Status 'SKIP' -Details 'Android did not report a MAIN/LAUNCHER activity for this installed package. Package diagnostics were saved; no guessed activity will be started.'
        }
    }

    if ($launchComponent) {
        Write-Status "Launching the already-installed package $PackageName via $launchComponent. No APK will be installed and no app data will be cleared."
        $launchOutput = Invoke-Adb -Arguments @('shell', 'am', 'start', '-W', '-n', $launchComponent) -AllowFailure
        Save-TextFile -Path (Join-Path $script:RunFolder 'launch-output.txt') -Content $launchOutput
        if ($launchOutput -match '(?im)(Error:\s|Exception|unable to resolve Intent|No activity found|Error type 3|does not exist)') {
            Add-Result -Name 'App launch/process' -Status 'FAIL' -Details ("Android could not start {0}: {1}" -f $launchComponent, $launchOutput.Trim())
        }
        else {
            $script:AppLaunchSucceeded = $true
            Start-Sleep -Seconds $LaunchWaitSeconds
            $pidOutput = Invoke-Adb -Arguments @('shell', 'pidof', $PackageName) -AllowFailure
            if ([string]::IsNullOrWhiteSpace($pidOutput)) {
                Add-Result -Name 'App launch/process' -Status 'FAIL' -Details 'Activity Manager accepted the start request, but no process ID was reported after the wait. Check launch-output.txt and crash-log-extract.txt.'
                $script:AppLaunchSucceeded = $false
            }
            else {
                Add-Result -Name 'App launch/process' -Status 'PASS' -Details ("Process is running; PID(s): {0}" -f $pidOutput.Trim())
            }
        }
    }
    else {
        $script:RunIncomplete = $true
        $pidOutput = Invoke-Adb -Arguments @('shell', 'pidof', $PackageName) -AllowFailure
        if ([string]::IsNullOrWhiteSpace($pidOutput)) {
            Add-Result -Name 'App launch/process' -Status 'SKIP' -Details 'The package is installed, but no launcher activity was resolved and the app process is not running. No launch was guessed.'
        }
        else {
            Add-Result -Name 'App launch/process' -Status 'INFO' -Details ("Package process is already running (PID(s): {0}), but no launcher activity was resolved. The runner will not assume it is the foreground screen." -f $pidOutput.Trim())
        }
    }

    if ($script:AppLaunchSucceeded) {
        if ($UiInventory) {
            Save-UiInventory
        }
        elseif ($CaptureUi) {
            $null = Get-UiHierarchy -Persist
            $screenshotPath = Save-Screenshot
            Add-Result -Name 'Initial UI evidence' -Status 'INFO' -Details ("Saved visible UI hierarchy and screenshot: {0}" -f (Split-Path -Leaf $screenshotPath))
        }
        else {
            Add-Result -Name 'UI capture' -Status 'SKIP' -Details 'Not requested. Use -UiInventory for a privacy-conscious control map, or -CaptureUi for full UI evidence that may include private content.'
        }

        if ($ScenarioPath) {
            Invoke-Scenario -Path $ScenarioPath
        }
        else {
            Add-Result -Name 'Interactive scenario' -Status 'SKIP' -Details 'No scenario supplied; no taps, swipes, text entry, Back, Home or Recents actions were sent.'
        }
    }
    else {
        if ($UiInventory) {
            Add-Result -Name 'Privacy-conscious UI inventory' -Status 'SKIP' -Details 'Skipped because the runner could not safely establish the app as the foreground activity. No UI hierarchy or screenshot was saved.'
        }
        elseif ($CaptureUi) {
            Add-Result -Name 'UI capture' -Status 'SKIP' -Details 'Skipped because the runner could not safely launch the package. No screenshot or UI inventory was captured.'
        }
        if ($ScenarioPath) {
            Add-Result -Name 'Interactive scenario' -Status 'SKIP' -Details 'Skipped because the runner could not safely establish the app as the foreground activity. No taps, swipes or keys were sent.'
        }
        else {
            Add-Result -Name 'Interactive scenario' -Status 'SKIP' -Details 'No scenario supplied, and no launchable app activity was established. No touches or keys were sent.'
        }
    }

    Save-LogcatEvidence

    $script:FinalizationStage = 'build text summary'
    $summary = New-Object System.Collections.Generic.List[string]
    $summary.Add('Android device test run')
    $summary.Add(('Run ID: {0}' -f $script:RunId))
    $summary.Add(('Device: {0}' -f $script:DeviceSerial))
    $summary.Add(('Package: {0}' -f $PackageName))
    $summary.Add(('APK: {0}' -f $(if ($ApkPath) { $ApkPath } else { '(already installed; no new APK supplied)' })))
    $summary.Add(('Launch activity override: {0}' -f $(if ($LaunchActivity) { $LaunchActivity } else { '(auto-resolved from installed package)' })))
    $summary.Add(('Install requested: {0}' -f [bool]$Install))
    $summary.Add(('UI evidence requested: {0}' -f [bool]$CaptureUi))
    $summary.Add(('Privacy-conscious UI inventory requested: {0}' -f [bool]$UiInventory))
    $summary.Add('')
    foreach ($result in $script:Results.ToArray()) {
        $summary.Add(('{0} | {1} | {2} | {3}' -f $result.Status, $result.Test, $result.Time, $result.Details))
    }
    $summary.Add('')
    if ($script:Failures.Count -gt 0) {
        $summary.Add(('OVERALL: FAIL ({0} failed test/check(s))' -f $script:Failures.Count))
    }
    elseif ($script:RunIncomplete) {
        $summary.Add('OVERALL: INCOMPLETE (the app was found, but a launchable activity was not established; UI and scenario checks did not run).')
    }
    else {
        $summary.Add('OVERALL: PASS for the checks that were actually run. A smoke pass is not full feature or accessibility certification.')
    }
    Save-TextFile -Path (Join-Path $script:RunFolder 'SUMMARY.txt') -Content ($summary.ToArray() -join [Environment]::NewLine)

    # Materialise generic lists as ordinary arrays before pipeline/JSON use.
    # This avoids a Windows PowerShell 5.1 binder failure seen on some hosts
    # when a generic List[object] is wrapped directly with @(...).
    $script:FinalizationStage = 'write CSV results'
    $resultsForReport = $script:Results.ToArray()
    $failuresForReport = $script:Failures.ToArray()
    $resultsForReport | Export-Csv -LiteralPath (Join-Path $script:RunFolder 'results.csv') -NoTypeInformation -Encoding UTF8

    $script:FinalizationStage = 'write JSON report'
    $jsonObject = [pscustomobject]@{
        runId = $script:RunId
        deviceSerial = $script:DeviceSerial
        packageName = $PackageName
        apkPath = $ApkPath
        launchActivity = $LaunchActivity
        installRequested = [bool]$Install
        runIncomplete = [bool]$script:RunIncomplete
        captureUi = [bool]$CaptureUi
        uiInventory = [bool]$UiInventory
        results = $resultsForReport
        failures = $failuresForReport
    }
    $jsonReport = $jsonObject | ConvertTo-Json -Depth 6
    Save-TextFile -Path (Join-Path $script:RunFolder 'report.json') -Content $jsonReport

    $script:FinalizationStage = 'create evidence ZIP'
    $zipPath = "$($script:RunFolder).zip"
    try {
        if (Test-Path -LiteralPath $zipPath) { Remove-Item -LiteralPath $zipPath -Force }
        Compress-Archive -Path (Join-Path $script:RunFolder '*') -DestinationPath $zipPath -Force -ErrorAction Stop
    }
    catch {
        $zipError = $_.Exception.Message
        Save-TextFile -Path (Join-Path $script:RunFolder 'ZIP-CREATION-WARNING.txt') -Content $zipError
        Write-Status "WARNING: Evidence files were saved, but ZIP creation failed: $zipError"
        $zipPath = '(ZIP creation failed; use the evidence folder)'
    }

    $script:FinalizationStage = 'display summary'
    Write-Host ''
    Write-Host '================ TEST SUMMARY ================' -ForegroundColor Cyan
    Get-Content -LiteralPath (Join-Path $script:RunFolder 'SUMMARY.txt')
    Write-Host ''
    Write-Host ("Evidence folder: {0}" -f $script:RunFolder)
    Write-Host ("Evidence ZIP:    {0}" -f $zipPath)

    if ($script:Failures.Count -gt 0) { exit 2 }
    if ($script:RunIncomplete) { exit 3 }
    exit 0
}
catch {
    $errorRecord = $_
    $message = $errorRecord.Exception.Message
    Write-Host ("TEST RUN ABORTED during '{0}': {1}" -f $script:FinalizationStage, $message) -ForegroundColor Red
    if ($script:RunFolder -and (Test-Path -LiteralPath $script:RunFolder)) {
        $diagnostic = @(
            ('Stage: {0}' -f $script:FinalizationStage),
            ('Message: {0}' -f $message),
            ('Category: {0}' -f $errorRecord.CategoryInfo),
            ('Position: {0}' -f $errorRecord.InvocationInfo.PositionMessage),
            ('Script stack: {0}' -f $errorRecord.ScriptStackTrace),
            ('Exception: {0}' -f $errorRecord.Exception.ToString())
        ) -join [Environment]::NewLine
        try { Save-TextFile -Path (Join-Path $script:RunFolder 'ABORTED.txt') -Content $diagnostic } catch { }
        try {
            if ($script:Results.Count -gt 0) {
                $script:Results.ToArray() | Export-Csv -LiteralPath (Join-Path $script:RunFolder 'results.csv') -NoTypeInformation -Encoding UTF8
            }
        } catch { }
        Write-Host ("Partial evidence folder: {0}" -f $script:RunFolder)
    }
    exit 1
}
)
        if (-not $bounds.Success) {
            throw "Matched UI element '$Value' resolved to a clickable node with invalid bounds '$boundsText'."
        }

        $resourceId = $clickNode.GetAttribute('resource-id')
        $className = $clickNode.GetAttribute('class')
        $targetKey = '{0}|{1}|{2}' -f $boundsText, $className, $resourceId
        if ($targetKeys.Add($targetKey)) {
            $targets.Add([pscustomobject]@{
                ClickNode = $clickNode
                Bounds = $bounds
                BoundsText = $boundsText
                Class = $className
                ResourceId = $resourceId
            })
        }
    }

    if ($matchedNodes -eq 0) { throw "No UI element matched $By='$Value'." }
    if ($targets.Count -eq 0) {
        throw "Selector $By='$Value' matched $matchedNodes node(s), but none resolved to a clickable control. Refusing to guess a coordinate."
    }
    if (($targets.Count -gt 1) -and ($Index -lt 0)) {
        throw ("Selector {0}='{1}' matched {2} distinct clickable targets ({3} hierarchy node matches). Add an explicit zero-based 'index' to the scenario step." -f $By, $Value, $targets.Count, $matchedNodes)
    }
    if ($Index -ge 0) {
        if ($Index -ge $targets.Count) { throw "Selector index $Index is out of range; matched $($targets.Count) distinct clickable targets." }
        $target = $targets[$Index]
    }
    else {
        $target = $targets[0]
    }

    $bounds = $target.Bounds
    $x1 = [int]$bounds.Groups[1].Value
    $y1 = [int]$bounds.Groups[2].Value
    $x2 = [int]$bounds.Groups[3].Value
    $y2 = [int]$bounds.Groups[4].Value
    return [pscustomobject]@{
        X = [int](($x1 + $x2) / 2)
        Y = [int](($y1 + $y2) / 2)
        Bounds = $target.BoundsText
        MatchedNodes = $matchedNodes
        DistinctTargets = $targets.Count
        TargetClass = $target.Class
        TargetResourceId = $target.ResourceId
    }
}

function Invoke-Scenario {
    param([string]$Path)
    if (-not (Test-Path -LiteralPath $Path)) { throw "Scenario file not found: $Path" }

    $scenario = Get-Content -LiteralPath $Path -Raw | ConvertFrom-Json
    if ($null -eq $scenario.PSObject.Properties['actions']) { throw 'Scenario JSON must contain an actions array.' }
    if ($scenario.actions -isnot [System.Array]) { throw 'Scenario actions must be a JSON array.' }
    if ($scenario.actions.Count -eq 0) {
        Add-Result -Name 'Interactive scenario' -Status 'SKIP' -Details 'Scenario contains no actions; no taps, swipes or keys were sent.'
        return
    }

    $requiresSwipe = @($scenario.actions | Where-Object { $_.type -eq 'swipe' }).Count -gt 0
    if ($requiresSwipe) {
        $null = Get-UiHierarchy
        if ($script:UiViewportWidth -le 0 -or $script:UiViewportHeight -le 0) {
            throw 'Could not determine the UIAutomator coordinate viewport. Refusing to send a swipe using unverified display dimensions.'
        }
        Add-Result -Name 'Gesture coordinate viewport' -Status 'INFO' -Details ("Using UIAutomator logical viewport {0} x {1} ({2}) for swipe geometry." -f $script:UiViewportWidth, $script:UiViewportHeight, $script:UiViewportBounds)
    }

    $stepNumber = 0
    foreach ($action in $scenario.actions) {
        $stepNumber++
        $name = $action.name
        if (-not $name) { $name = "Step $stepNumber ($($action.type))" }
        try {
            switch ($action.type) {
                'tap' {
                    if (-not $action.by -or -not $action.value) { throw 'tap requires by and value.' }
                    $xml = Get-UiHierarchy
                    $index = -1
                    if ($null -ne $action.index) { $index = [int]$action.index }
                    $target = Get-ClickableBounds -Xml $xml -By $action.by -Value ([string]$action.value) -Index $index
                    Invoke-Adb -Arguments @('shell', 'input', 'tap', [string]$target.X, [string]$target.Y) | Out-Null
                    Start-Sleep -Milliseconds 900
                    Add-Result -Name $name -Status 'PASS' -Details ("Tapped {0}='{1}' at {2},{3}; matched bounds {4}" -f $action.by, $action.value, $target.X, $target.Y, $target.Bounds)
                }
                'swipe' {
                    $direction = ([string]$action.direction).ToLowerInvariant()
                    $duration = 450
                    if ($null -ne $action.durationMs) { $duration = [int]$action.durationMs }
                    if ($duration -lt 100 -or $duration -gt 3000) { throw 'swipe durationMs must be between 100 and 3000.' }
                    $cx = [int]($script:ScreenWidth * 0.50)
                    $cy = [int]($script:ScreenHeight * 0.50)
                    switch ($direction) {
                        'up'    { $x1 = $cx; $y1 = [int]($script:ScreenHeight * 0.78); $x2 = $cx; $y2 = [int]($script:ScreenHeight * 0.25) }
                        'down'  { $x1 = $cx; $y1 = [int]($script:ScreenHeight * 0.25); $x2 = $cx; $y2 = [int]($script:ScreenHeight * 0.78) }
                        'left'  { $x1 = [int]($script:ScreenWidth * 0.82); $y1 = $cy; $x2 = [int]($script:ScreenWidth * 0.18); $y2 = $cy }
                        'right' { $x1 = [int]($script:ScreenWidth * 0.18); $y1 = $cy; $x2 = [int]($script:ScreenWidth * 0.82); $y2 = $cy }
                        default { throw "Unsupported swipe direction '$direction'. Use up, down, left or right." }
                    }
                    Invoke-Adb -Arguments @('shell', 'input', 'swipe', [string]$x1, [string]$y1, [string]$x2, [string]$y2, [string]$duration) | Out-Null
                    Start-Sleep -Milliseconds 900
                    Add-Result -Name $name -Status 'PASS' -Details ("Swiped {0} across the app area ({1},{2} to {3},{4}); duration {5} ms" -f $direction, $x1, $y1, $x2, $y2, $duration)
                }
                'key' {
                    $keyName = ([string]$action.key).ToUpperInvariant()
                    $keyCodes = @{
                        'BACK' = '4'; 'HOME' = '3'; 'RECENTS' = '187'; 'ENTER' = '66'; 'TAB' = '61';
                        'ESCAPE' = '111'; 'DPAD_UP' = '19'; 'DPAD_DOWN' = '20'; 'DPAD_LEFT' = '21'; 'DPAD_RIGHT' = '22'
                    }
                    if (-not $keyCodes.ContainsKey($keyName)) { throw "Unsupported key '$keyName'. Allowed: BACK, HOME, RECENTS, ENTER, TAB, ESCAPE, DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT." }
                    Invoke-Adb -Arguments @('shell', 'input', 'keyevent', $keyCodes[$keyName]) | Out-Null
                    Start-Sleep -Milliseconds 700
                    Add-Result -Name $name -Status 'PASS' -Details ("Sent Android key event {0} ({1})" -f $keyName, $keyCodes[$keyName])
                }
                'wait' {
                    $seconds = [int]$action.seconds
                    if ($seconds -lt 1 -or $seconds -gt 60) { throw 'wait seconds must be between 1 and 60.' }
                    Start-Sleep -Seconds $seconds
                    Add-Result -Name $name -Status 'PASS' -Details ("Waited {0} seconds" -f $seconds)
                }
                'assertVisible' {
                    if (-not $action.by -or -not $action.value) { throw 'assertVisible requires by and value.' }
                    $xml = Get-UiHierarchy
                    $attribute = switch ($action.by) {
                        'text' { 'text' }
                        'contentDescription' { 'content-desc' }
                        'resourceId' { 'resource-id' }
                        default { throw "Unsupported selector type '$($action.by)'." }
                    }
                    $matches = @($xml.SelectNodes('//node') | Where-Object { [string]::Equals($_.GetAttribute($attribute), [string]$action.value, [StringComparison]::OrdinalIgnoreCase) })
                    if ($matches.Count -eq 0) { throw "Expected visible element $($action.by)='$($action.value)' was not found." }
                    Add-Result -Name $name -Status 'PASS' -Details ("Found visible {0}='{1}' ({2} match(es))" -f $action.by, $action.value, $matches.Count)
                }
                default { throw "Unknown action type '$($action.type)'. Supported: tap, swipe, key, wait, assertVisible." }
            }
            if ($CaptureUi) {
                $null = Get-UiHierarchy -Persist
                $screenshotPath = Save-Screenshot
                Add-Result -Name ("$name UI evidence") -Status 'INFO' -Details ("Saved hierarchy and screenshot: {0}" -f (Split-Path -Leaf $screenshotPath))
            }
        }
        catch {
            Add-Result -Name $name -Status 'FAIL' -Details $_.Exception.Message
            throw
        }
    }
}

function Save-DeviceDiagnostics {
    $details = New-Object System.Collections.Generic.List[string]
    $queries = @(
        @{ Name = 'manufacturer'; Args = @('shell', 'getprop', 'ro.product.manufacturer') },
        @{ Name = 'model'; Args = @('shell', 'getprop', 'ro.product.model') },
        @{ Name = 'device'; Args = @('shell', 'getprop', 'ro.product.device') },
        @{ Name = 'android_release'; Args = @('shell', 'getprop', 'ro.build.version.release') },
        @{ Name = 'android_sdk'; Args = @('shell', 'getprop', 'ro.build.version.sdk') },
        @{ Name = 'build_fingerprint'; Args = @('shell', 'getprop', 'ro.build.fingerprint') },
        @{ Name = 'display_size'; Args = @('shell', 'wm', 'size') },
        @{ Name = 'display_density'; Args = @('shell', 'wm', 'density') },
        @{ Name = 'accessibility_enabled'; Args = @('shell', 'settings', 'get', 'secure', 'accessibility_enabled') },
        @{ Name = 'enabled_accessibility_services'; Args = @('shell', 'settings', 'get', 'secure', 'enabled_accessibility_services') },
        @{ Name = 'navigation_mode_setting'; Args = @('shell', 'settings', 'get', 'secure', 'navigation_mode') }
    )
    foreach ($query in $queries) {
        $value = Invoke-Adb -Arguments $query.Args -AllowFailure
        $details.Add(("{0}: {1}" -f $query.Name, $value.Trim()))
    }
    Save-TextFile -Path (Join-Path $script:RunFolder 'device-info.txt') -Content ($details -join [Environment]::NewLine)

    $packageDump = Invoke-Adb -Arguments @('shell', 'dumpsys', 'package', $PackageName) -AllowFailure
    Save-TextFile -Path (Join-Path $script:RunFolder 'package-info.txt') -Content $packageDump

    $activityDump = Invoke-Adb -Arguments @('shell', 'dumpsys', 'activity', 'activities') -AllowFailure
    Save-TextFile -Path (Join-Path $script:RunFolder 'activity-info.txt') -Content $activityDump
}

function Save-LogcatEvidence {
    $logcat = Invoke-Adb -Arguments @('logcat', '-d', '-v', 'threadtime') -AllowFailure
    $allLines = @($logcat -split "`r?`n")
    $marker = "*DEVICE_TEST_RUN*BEGIN $($script:RunId)*"
    $start = -1
    for ($i = 0; $i -lt $allLines.Count; $i++) {
        if ($allLines[$i] -like $marker) { $start = $i; break }
    }
    if ($start -lt 0) {
        Save-TextFile -Path (Join-Path $script:RunFolder 'crash-log-extract.txt') -Content 'The run marker was not found in logcat, so a reliable post-run-only crash scan could not be performed.'
        Add-Result -Name 'Crash/ANR log scan' -Status 'INFO' -Details 'Could not delimit this run in logcat; no historical logs were scanned to avoid false positives.'
        return
    }
    $relevant = @($allLines | Select-Object -Skip $start)

    $crashPattern = 'FATAL EXCEPTION|ANR in|Fatal signal|am_crash|Force finishing activity|Process:\s+' + [regex]::Escape($PackageName)
    $crashIndexes = New-Object System.Collections.Generic.List[int]
    for ($i = 0; $i -lt $relevant.Count; $i++) {
        if ($relevant[$i] -match $crashPattern) { $crashIndexes.Add($i) }
    }

    $selected = New-Object System.Collections.Generic.SortedSet[int]
    foreach ($index in $crashIndexes) {
        $from = [Math]::Max(0, $index - 2)
        $to = [Math]::Min($relevant.Count - 1, $index + 35)
        for ($j = $from; $j -le $to; $j++) { [void]$selected.Add($j) }
    }
    $crashLines = New-Object System.Collections.Generic.List[string]
    foreach ($index in $selected) { $crashLines.Add($relevant[$index]) }

    Save-TextFile -Path (Join-Path $script:RunFolder 'crash-log-extract.txt') -Content ($crashLines -join [Environment]::NewLine)
    if ($crashIndexes.Count -gt 0) {
        Add-Result -Name 'Crash/ANR log scan' -Status 'FAIL' -Details ("Found {0} crash/ANR indicator(s). See crash-log-extract.txt" -f $crashIndexes.Count)
    }
    else {
        Add-Result -Name 'Crash/ANR log scan' -Status 'PASS' -Details 'No recognised crash or ANR signatures found after the run marker. This is not proof of zero defects.'
    }
}

try {
    if ($Install -and -not $ApkPath) { throw '-Install requires -ApkPath.' }
    if ($UiInventory -and $CaptureUi) { throw '-UiInventory and -CaptureUi cannot be combined. Use the privacy-conscious inventory alone, or explicitly choose full UI capture in a separate run.' }
    if ($UiInventory -and $ScenarioPath) { throw '-UiInventory is discovery-only and cannot be combined with -ScenarioPath. No touches or keys will be sent during inventory mode.' }
    if ($ApkPath) {
        if (-not (Test-Path -LiteralPath $ApkPath -PathType Leaf)) { throw "APK file not found: $ApkPath" }
        $ApkPath = (Resolve-Path -LiteralPath $ApkPath).Path
        if (-not $PackageName) { $PackageName = Get-ApkPackage -Path $ApkPath }
    }
    if (-not $PackageName) { $PackageName = 'com.localchat.app' }
    if ($PackageName -notmatch '^[A-Za-z0-9_]+(\.[A-Za-z0-9_]+)+$') { throw "PackageName does not look like a valid Android application ID: $PackageName" }

    $script:AdbPath = Find-Adb
    Select-Device

    $safePackage = $PackageName -replace '[^A-Za-z0-9._-]', '_'
    $safeSerial = $script:DeviceSerial -replace '[^A-Za-z0-9._-]', '_'
    $script:RunFolder = Join-Path $EvidenceRoot ("{0}-{1}-{2}" -f $script:RunId, $safePackage, $safeSerial)
    New-Item -ItemType Directory -Path $script:RunFolder -Force | Out-Null

    Save-DeviceDiagnostics
    Get-ScreenSize

    if ($Install) {
        Write-Status "Installing $ApkPath as an in-place update (no uninstall and no data clear)."
        $installOutput = Invoke-Adb -Arguments @('install', '-r', '-t', $ApkPath)
        Save-TextFile -Path (Join-Path $script:RunFolder 'install-output.txt') -Content $installOutput
        if ($installOutput -notmatch '(?m)^Success\s*$') { throw "ADB did not report a successful install: $installOutput" }
        Add-Result -Name 'APK installation' -Status 'PASS' -Details 'Installed with adb install -r -t; existing app data was not intentionally cleared.'
    }
    elseif ($ApkPath) {
        Add-Result -Name 'APK installation' -Status 'SKIP' -Details 'No -Install switch supplied. APK package identity was read, but the installed app was left untouched.'
    }
    else {
        Add-Result -Name 'APK installation' -Status 'SKIP' -Details 'No APK supplied; testing the already-installed package.'
    }

    $installedPath = Invoke-Adb -Arguments @('shell', 'pm', 'path', $PackageName) -AllowFailure
    if ($installedPath -notmatch 'package:') {
        throw "Package '$PackageName' is not installed on $($script:DeviceSerial). Supply -ApkPath -Install, or install it manually first."
    }
    Add-Result -Name 'Installed package check' -Status 'PASS' -Details ("{0}: {1}" -f $PackageName, (($installedPath -split "`r?`n") -join '; '))

    # Identify whether Android classifies the already-installed package as a
    # system package. An updated system app may have its active APK under
    # /data/app while still retaining its system-app classification.
    $systemPackageOutput = Invoke-Adb -Arguments @('shell', 'pm', 'list', 'packages', '-s', $PackageName) -AllowFailure
    $thirdPartyPackageOutput = Invoke-Adb -Arguments @('shell', 'pm', 'list', 'packages', '-3', $PackageName) -AllowFailure
    $originText = @(
        'Package: ' + $PackageName,
        'Active APK path:',
        $installedPath,
        'System-package query:',
        $systemPackageOutput,
        'Third-party-package query:',
        $thirdPartyPackageOutput,
        'Note: an updated system app can have its active APK stored under /data/app.'
    ) -join [Environment]::NewLine
    Save-TextFile -Path (Join-Path $script:RunFolder 'package-origin.txt') -Content $originText
    if ($systemPackageOutput -match ('(?m)^package:' + [regex]::Escape($PackageName) + '$')) {
        Add-Result -Name 'Installed package classification' -Status 'INFO' -Details 'Android lists this package as a system package. Its active APK path may nevertheless be under /data/app if it has received an update.'
    }
    elseif ($thirdPartyPackageOutput -match ('(?m)^package:' + [regex]::Escape($PackageName) + '$')) {
        Add-Result -Name 'Installed package classification' -Status 'INFO' -Details 'Android lists this package as a third-party package; package-origin.txt contains the raw Package Manager output.'
    }
    else {
        Add-Result -Name 'Installed package classification' -Status 'INFO' -Details 'Package Manager did not classify the package using the standard system/third-party lists; see package-origin.txt and package-info.txt.'
    }

    Invoke-Adb -Arguments @('shell', 'log', '-t', 'DEVICE_TEST_RUN', "BEGIN $($script:RunId)") -AllowFailure | Out-Null

    # Do not assume the package has a conventional launcher activity. Resolve
    # the actual MAIN/LAUNCHER component first, and preserve the diagnostic
    # output if the package has no launcher entry point.
    $launchComponent = $null
    $resolutionOutput = $null
    if ($LaunchActivity) {
        if ($LaunchActivity.Contains('/')) {
            $launchComponent = $LaunchActivity
        }
        elseif ($LaunchActivity.StartsWith('.')) {
            $launchComponent = "$PackageName/$LaunchActivity"
        }
        else {
            $launchComponent = "$PackageName/$LaunchActivity"
        }
        Add-Result -Name 'Launcher activity resolution' -Status 'INFO' -Details ("Using explicitly supplied component: {0}" -f $launchComponent)
    }
    else {
        $resolutionOutput = Invoke-Adb -Arguments @(
            'shell', 'cmd', 'package', 'resolve-activity', '--brief',
            '-a', 'android.intent.action.MAIN',
            '-c', 'android.intent.category.LAUNCHER',
            $PackageName
        ) -AllowFailure
        Save-TextFile -Path (Join-Path $script:RunFolder 'launcher-resolution.txt') -Content $resolutionOutput
        $componentMatch = [regex]::Match($resolutionOutput, '(?m)^\s*([A-Za-z0-9_.$]+/[A-Za-z0-9_.$]+)\s*$')
        if ($componentMatch.Success) {
            $launchComponent = $componentMatch.Groups[1].Value.Trim()
            Add-Result -Name 'Launcher activity resolution' -Status 'PASS' -Details ("Package Manager resolved {0}" -f $launchComponent)
        }
        else {
            Add-Result -Name 'Launcher activity resolution' -Status 'SKIP' -Details 'Android did not report a MAIN/LAUNCHER activity for this installed package. Package diagnostics were saved; no guessed activity will be started.'
        }
    }

    if ($launchComponent) {
        Write-Status "Launching the already-installed package $PackageName via $launchComponent. No APK will be installed and no app data will be cleared."
        $launchOutput = Invoke-Adb -Arguments @('shell', 'am', 'start', '-W', '-n', $launchComponent) -AllowFailure
        Save-TextFile -Path (Join-Path $script:RunFolder 'launch-output.txt') -Content $launchOutput
        if ($launchOutput -match '(?im)(Error:\s|Exception|unable to resolve Intent|No activity found|Error type 3|does not exist)') {
            Add-Result -Name 'App launch/process' -Status 'FAIL' -Details ("Android could not start {0}: {1}" -f $launchComponent, $launchOutput.Trim())
        }
        else {
            $script:AppLaunchSucceeded = $true
            Start-Sleep -Seconds $LaunchWaitSeconds
            $pidOutput = Invoke-Adb -Arguments @('shell', 'pidof', $PackageName) -AllowFailure
            if ([string]::IsNullOrWhiteSpace($pidOutput)) {
                Add-Result -Name 'App launch/process' -Status 'FAIL' -Details 'Activity Manager accepted the start request, but no process ID was reported after the wait. Check launch-output.txt and crash-log-extract.txt.'
                $script:AppLaunchSucceeded = $false
            }
            else {
                Add-Result -Name 'App launch/process' -Status 'PASS' -Details ("Process is running; PID(s): {0}" -f $pidOutput.Trim())
            }
        }
    }
    else {
        $script:RunIncomplete = $true
        $pidOutput = Invoke-Adb -Arguments @('shell', 'pidof', $PackageName) -AllowFailure
        if ([string]::IsNullOrWhiteSpace($pidOutput)) {
            Add-Result -Name 'App launch/process' -Status 'SKIP' -Details 'The package is installed, but no launcher activity was resolved and the app process is not running. No launch was guessed.'
        }
        else {
            Add-Result -Name 'App launch/process' -Status 'INFO' -Details ("Package process is already running (PID(s): {0}), but no launcher activity was resolved. The runner will not assume it is the foreground screen." -f $pidOutput.Trim())
        }
    }

    if ($script:AppLaunchSucceeded) {
        if ($UiInventory) {
            Save-UiInventory
        }
        elseif ($CaptureUi) {
            $null = Get-UiHierarchy -Persist
            $screenshotPath = Save-Screenshot
            Add-Result -Name 'Initial UI evidence' -Status 'INFO' -Details ("Saved visible UI hierarchy and screenshot: {0}" -f (Split-Path -Leaf $screenshotPath))
        }
        else {
            Add-Result -Name 'UI capture' -Status 'SKIP' -Details 'Not requested. Use -UiInventory for a privacy-conscious control map, or -CaptureUi for full UI evidence that may include private content.'
        }

        if ($ScenarioPath) {
            Invoke-Scenario -Path $ScenarioPath
        }
        else {
            Add-Result -Name 'Interactive scenario' -Status 'SKIP' -Details 'No scenario supplied; no taps, swipes, text entry, Back, Home or Recents actions were sent.'
        }
    }
    else {
        if ($UiInventory) {
            Add-Result -Name 'Privacy-conscious UI inventory' -Status 'SKIP' -Details 'Skipped because the runner could not safely establish the app as the foreground activity. No UI hierarchy or screenshot was saved.'
        }
        elseif ($CaptureUi) {
            Add-Result -Name 'UI capture' -Status 'SKIP' -Details 'Skipped because the runner could not safely launch the package. No screenshot or UI inventory was captured.'
        }
        if ($ScenarioPath) {
            Add-Result -Name 'Interactive scenario' -Status 'SKIP' -Details 'Skipped because the runner could not safely establish the app as the foreground activity. No taps, swipes or keys were sent.'
        }
        else {
            Add-Result -Name 'Interactive scenario' -Status 'SKIP' -Details 'No scenario supplied, and no launchable app activity was established. No touches or keys were sent.'
        }
    }

    Save-LogcatEvidence

    $script:FinalizationStage = 'build text summary'
    $summary = New-Object System.Collections.Generic.List[string]
    $summary.Add('Android device test run')
    $summary.Add(('Run ID: {0}' -f $script:RunId))
    $summary.Add(('Device: {0}' -f $script:DeviceSerial))
    $summary.Add(('Package: {0}' -f $PackageName))
    $summary.Add(('APK: {0}' -f $(if ($ApkPath) { $ApkPath } else { '(already installed; no new APK supplied)' })))
    $summary.Add(('Launch activity override: {0}' -f $(if ($LaunchActivity) { $LaunchActivity } else { '(auto-resolved from installed package)' })))
    $summary.Add(('Install requested: {0}' -f [bool]$Install))
    $summary.Add(('UI evidence requested: {0}' -f [bool]$CaptureUi))
    $summary.Add(('Privacy-conscious UI inventory requested: {0}' -f [bool]$UiInventory))
    $summary.Add('')
    foreach ($result in $script:Results.ToArray()) {
        $summary.Add(('{0} | {1} | {2} | {3}' -f $result.Status, $result.Test, $result.Time, $result.Details))
    }
    $summary.Add('')
    if ($script:Failures.Count -gt 0) {
        $summary.Add(('OVERALL: FAIL ({0} failed test/check(s))' -f $script:Failures.Count))
    }
    elseif ($script:RunIncomplete) {
        $summary.Add('OVERALL: INCOMPLETE (the app was found, but a launchable activity was not established; UI and scenario checks did not run).')
    }
    else {
        $summary.Add('OVERALL: PASS for the checks that were actually run. A smoke pass is not full feature or accessibility certification.')
    }
    Save-TextFile -Path (Join-Path $script:RunFolder 'SUMMARY.txt') -Content ($summary.ToArray() -join [Environment]::NewLine)

    # Materialise generic lists as ordinary arrays before pipeline/JSON use.
    # This avoids a Windows PowerShell 5.1 binder failure seen on some hosts
    # when a generic List[object] is wrapped directly with @(...).
    $script:FinalizationStage = 'write CSV results'
    $resultsForReport = $script:Results.ToArray()
    $failuresForReport = $script:Failures.ToArray()
    $resultsForReport | Export-Csv -LiteralPath (Join-Path $script:RunFolder 'results.csv') -NoTypeInformation -Encoding UTF8

    $script:FinalizationStage = 'write JSON report'
    $jsonObject = [pscustomobject]@{
        runId = $script:RunId
        deviceSerial = $script:DeviceSerial
        packageName = $PackageName
        apkPath = $ApkPath
        launchActivity = $LaunchActivity
        installRequested = [bool]$Install
        runIncomplete = [bool]$script:RunIncomplete
        captureUi = [bool]$CaptureUi
        uiInventory = [bool]$UiInventory
        results = $resultsForReport
        failures = $failuresForReport
    }
    $jsonReport = $jsonObject | ConvertTo-Json -Depth 6
    Save-TextFile -Path (Join-Path $script:RunFolder 'report.json') -Content $jsonReport

    $script:FinalizationStage = 'create evidence ZIP'
    $zipPath = "$($script:RunFolder).zip"
    try {
        if (Test-Path -LiteralPath $zipPath) { Remove-Item -LiteralPath $zipPath -Force }
        Compress-Archive -Path (Join-Path $script:RunFolder '*') -DestinationPath $zipPath -Force -ErrorAction Stop
    }
    catch {
        $zipError = $_.Exception.Message
        Save-TextFile -Path (Join-Path $script:RunFolder 'ZIP-CREATION-WARNING.txt') -Content $zipError
        Write-Status "WARNING: Evidence files were saved, but ZIP creation failed: $zipError"
        $zipPath = '(ZIP creation failed; use the evidence folder)'
    }

    $script:FinalizationStage = 'display summary'
    Write-Host ''
    Write-Host '================ TEST SUMMARY ================' -ForegroundColor Cyan
    Get-Content -LiteralPath (Join-Path $script:RunFolder 'SUMMARY.txt')
    Write-Host ''
    Write-Host ("Evidence folder: {0}" -f $script:RunFolder)
    Write-Host ("Evidence ZIP:    {0}" -f $zipPath)

    if ($script:Failures.Count -gt 0) { exit 2 }
    if ($script:RunIncomplete) { exit 3 }
    exit 0
}
catch {
    $errorRecord = $_
    $message = $errorRecord.Exception.Message
    Write-Host ("TEST RUN ABORTED during '{0}': {1}" -f $script:FinalizationStage, $message) -ForegroundColor Red
    if ($script:RunFolder -and (Test-Path -LiteralPath $script:RunFolder)) {
        $diagnostic = @(
            ('Stage: {0}' -f $script:FinalizationStage),
            ('Message: {0}' -f $message),
            ('Category: {0}' -f $errorRecord.CategoryInfo),
            ('Position: {0}' -f $errorRecord.InvocationInfo.PositionMessage),
            ('Script stack: {0}' -f $errorRecord.ScriptStackTrace),
            ('Exception: {0}' -f $errorRecord.Exception.ToString())
        ) -join [Environment]::NewLine
        try { Save-TextFile -Path (Join-Path $script:RunFolder 'ABORTED.txt') -Content $diagnostic } catch { }
        try {
            if ($script:Results.Count -gt 0) {
                $script:Results.ToArray() | Export-Csv -LiteralPath (Join-Path $script:RunFolder 'results.csv') -NoTypeInformation -Encoding UTF8
            }
        } catch { }
        Write-Host ("Partial evidence folder: {0}" -f $script:RunFolder)
    }
    exit 1
}
