# Group Checker - Facebook Automation with ML Kit

An Android app that automatically scrolls Facebook feeds and uses Google ML Kit Object Detection to detect phones in posts. When a phone is detected, the app pauses scrolling and plays an alert sound.

## Features

- **Automated Feed Scrolling**: Uses AccessibilityService to scroll Facebook feed
- **ML Kit Phone Detection**: Real-time object detection filtering for "Cell Phone"
- **Live Debug Console**: Floating overlay showing inference times and detection results
- **Global Crash Handler**: Custom crash screen with Copy/Share functionality
- **Resume Control**: Overlay button to resume scrolling after detection

## Requirements

- Android 11+ (API 30) - Required for AccessibilityService screenshot capability
- ~100MB free storage for ML Kit model download

## Installation

1. Build the APK:
   ```bash
   ./gradlew assembleDebug
   ```
2. Install the APK from `app/build/outputs/apk/debug/app-debug.apk`

## Setup Permissions

### 1. Overlay Permission (Draw over other apps)

Enable this to show the floating debug console and phone detection alerts.

1. Open app → Tap "Grant" next to Overlay Permission
2. Toggle ON "Allow display over other apps"
3. Return to the app

### 2. Accessibility Service

Enable this to allow the app to scroll Facebook and take screenshots.

1. Open app → Tap "Enable" next to Accessibility Service  
2. Find "Group Checker" in the list
3. Toggle ON and confirm the permission dialog
4. Return to the app

## Usage

1. **Start Facebook**: Open the Facebook app and navigate to your feed
2. **Start Automation**: Return to Group Checker and tap "▶️ Start"
3. **Monitor**: Watch the floating debug console for detection logs
4. **Phone Detected**: When a phone is detected:
   - An alert sound plays
   - Scrolling pauses
   - A "Resume" button appears
5. **Resume**: Tap "▶️ Resume Scrolling" to continue

## Debug Log Interpretation

```
[HH:mm:ss.SSS] Scroll: success
[HH:mm:ss.SSS] Inference: 45ms | Phone: false | Labels: Person (85%)
[HH:mm:ss.SSS] 📱 PHONE DETECTED! Pausing...
```

| Field | Description |
|-------|-------------|
| `Scroll` | Whether the scroll gesture succeeded |
| `Inference` | ML model processing time in milliseconds |
| `Phone` | Whether a phone/mobile device was detected |
| `Labels` | Top detected objects with confidence % |

## Troubleshooting

**App crashes silently?**  
→ The GlobalCrashHandler should catch this. Check for a crash report screen.

**Debug console not showing?**  
→ Ensure Overlay permission is granted.

**Automation not working?**  
→ Make sure Accessibility Service is enabled and you're on Facebook.

**No detections?**  
→ ML Kit uses a general object model. Phone detection requires visible devices in photos.

## Tech Stack

- Kotlin + Coroutines
- ViewBinding
- Google ML Kit Object Detection
- AccessibilityService API
- WindowManager overlays

## Disclaimer

⚠️ Automating Facebook interactions may violate Facebook's Terms of Service. This app is for educational and personal use only.
