LANTERN ANDROID DEVICE TEST RUNNER — VERSION 5
===============================================

PURPOSE
-------
This is a standalone Windows PowerShell / ADB test harness. It tests the
already-installed Android package by default. It is not an APK installer
unless the caller explicitly supplies both -ApkPath and -Install.

NEW IN VERSION 5: PRIVACY-CONSCIOUS UI INVENTORY
-------------------------------------------------
Run:
  .\Lantern-Device-Test.ps1 -UiInventory

This mode:
- launches the already-installed com.localchat.app package (unless a package
  name is explicitly supplied);
- waits for the app launch interval;
- reads Android's UI Automator hierarchy into memory;
- writes ui-inventory.json and ui-inventory.txt containing interactive,
  focusable and scrollable node metadata, resource IDs, class names, enabled
  state and bounds;
- retains short text/content-description labels only for conventional native
  controls such as Button, Switch, CheckBox, RadioButton, Spinner and SeekBar;
- omits editable-field contents and ordinary TextView, WebView and generic
  View/Compose text values;
- does not save screenshots or the raw UI hierarchy;
- does not send taps, swipes, text input, Back, Home or Recents events.

The raw hierarchy is used in memory and the temporary local XML file is deleted
before inventory output is written. The temporary device-side XML is also
removed after retrieval.

DEFAULT TEST MODE
-----------------
Running without switches:
  .\Lantern-Device-Test.ps1

Performs a smoke test against the already-installed com.localchat.app package.
No APK is installed, no app data is cleared, and no touch/key events are sent.

PRIVACY
-------
Default evidence root:
  C:\store\personal-lab\docs\evidence\lantern-release\device-tests

Each run receives a timestamped folder and ZIP. Inventory output is intended to
be suitable for reviewing UI controls without exporting message contents.
The conventional-control label allowlist reduces accidental disclosure but is
not a mathematical guarantee; inspect output before sharing it. Do not use
-CaptureUi unless you intentionally want full UI XML and screenshots, which may
contain private conversation content.

REQUIREMENTS
------------
- Windows PowerShell 5.1 or PowerShell 7.
- Android SDK Platform-Tools (adb.exe) on PATH or Android SDK environment vars.
- USB debugging enabled, phone unlocked, and ADB computer authorised.

EXAMPLES
--------
Smoke-test existing installation:
  .\Lantern-Device-Test.ps1

Discover controls without saving chat text or screenshots:
  .\Lantern-Device-Test.ps1 -UiInventory

Use a longer post-launch settle period:
  .\Lantern-Device-Test.ps1 -UiInventory -LaunchWaitSeconds 15

Set evidence folder explicitly:
  .\Lantern-Device-Test.ps1 -UiInventory -EvidenceRoot 'C:\store\personal-lab\docs\evidence\lantern-release\device-tests'

Choose a device if more than one is connected:
  .\Lantern-Device-Test.ps1 -Serial 'ZY22KDFFBS' -UiInventory

The -UiInventory mode cannot be combined with -CaptureUi or -ScenarioPath.
It is deliberately a read-only discovery pass. After inspecting the inventory,
we can create a specific scenario file with deliberate selectors and expected
screen states.

THREE-BUTTON NAVIGATION
-----------------------
No navigation settings are changed. Future scenario swipes use ordinary
screen touch coordinates; Back, Home and Recents use Android key events. The
inventory-only mode sends none of these.

SAFETY
------
The script never invokes adb uninstall or pm clear. The -Install switch is
opt-in and requires -ApkPath; avoid it for a valuable existing installation
until the update signature and migration risk have been explicitly checked.
