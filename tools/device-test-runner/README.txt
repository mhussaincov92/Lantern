LANTERN ANDROID DEVICE TEST RUNNER — VERSION 6
===============================================

PURPOSE
-------
This is a standalone Windows PowerShell / ADB test harness. It tests the
already-installed Android package by default. It is not an APK installer
unless the caller explicitly supplies both -ApkPath and -Install.

NEW IN VERSION 6: COMPOSE-AWARE UI INVENTORY AND ORIENTATION-SAFE GESTURES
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
- retains short developer-supplied content descriptions on actionable nodes,
  including Compose controls represented as android.view.View;
- excludes dynamic descriptions that may contain server addresses or
  conversation titles;
- resolves duplicate Compose semantic labels to their nearest clickable
  ancestor and collapses repeated hierarchy matches that share the same
  clickable bounds; genuinely separate matching controls still require an
  explicit scenario index;
- omits editable-field contents and ordinary TextView, WebView and generic
  View/Compose text values;
- records the UIAutomator root-bounds viewport separately from Android's
  reported panel dimensions, so rotated landscape coordinates are not confused
  with the panel's natural portrait dimensions;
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

FIRST INTERACTION SCENARIO
--------------------------
A non-destructive Chat-to-Settings navigation check is included:

  .\\Lantern-Device-Test.ps1 -ScenarioPath .\\scenarios\\chat-settings-back.json -LaunchWaitSeconds 15

It:
- verifies the Chat toolbar exposes the Settings action;
- taps Settings by its accessibility content description;
- verifies the Settings screen title;
- sends Android BACK (the same system Back action used by three-button navigation);
- verifies the Chat toolbar's New chat action returns.

It does not edit settings, send a chat message, start network discovery, install an
APK, or clear app data. It is intended as the first controlled interaction test.
Review the scenario and ensure the phone is on Lantern's Chat screen before use.

VOICE INPUT ACCESSIBILITY REGRESSION SCENARIO
--------------------------------------------
A focused voice-composer check is included:

  .\\Lantern-Device-Test.ps1 -ScenarioPath .\\scenarios\\voice-input-controls.json -LaunchWaitSeconds 15

Preconditions:
- Lantern is on the Chat screen.
- Microphone permission has already been granted.
- Android has a usable speech-recognition provider selected.

The scenario starts voice input, confirms that the message field and both
voice-stop actions remain in the UI accessibility hierarchy, then stops voice
input and confirms the start action returns. It does not submit a message or
change settings. It does briefly activate the microphone, so run it in a quiet,
private environment and review the result ZIP before sharing it.

Gesture safety:
- a scenario containing a swipe first reads the live UIAutomator root bounds;
- swipe geometry uses that logical viewport, which follows the current rotation;
- if the viewport cannot be established, the runner refuses to send the swipe.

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
