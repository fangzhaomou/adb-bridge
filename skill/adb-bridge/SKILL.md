---
name: adb-bridge
description: Control remote Android devices through an AdbBridge tablet gateway over LAN HTTP API. Use when the user wants to discover devices attached to their AdbBridge tablet (via USB OTG or Wi-Fi), enable wireless ADB (`tcpip 5555`), inspect screenshots or UI trees, tap/swipe/type on a remote device, run `adb shell` commands, install APKs, or read `logcat` remotely.
---

# AdbBridge Remote Device Skill

Use this skill to operate Android devices attached to a user's **AdbBridge** tablet gateway on the local network.

## Prerequisites

The user must start the API gateway manually in the **AdbBridge** app (`AI 网关` tab) and provide two environment variables (or pass `--url` and `--token` explicitly):

```bash
export ADB_BRIDGE_URL="http://<tablet-lan-ip>:18686"
export ADB_BRIDGE_TOKEN="<64-hex-bearer-token>"
```

All commands below use the bundled zero-dependency Python helper `scripts/adb_bridge_cli.py` relative to this skill directory.

## Recommended Workflow

1. **Check gateway health and list connected devices** first:
   ```bash
   python3 scripts/adb_bridge_cli.py health
   python3 scripts/adb_bridge_cli.py devices
   ```
2. **Switch a USB OTG device to Wireless ADB** (when requested):
   ```bash
   python3 scripts/adb_bridge_cli.py enable-wireless <usb_serial> --port 5555
   ```
   Or discover / connect / pair wireless devices directly:
   ```bash
   python3 scripts/adb_bridge_cli.py mdns
   python3 scripts/adb_bridge_cli.py scan --port 5555
   python3 scripts/adb_bridge_cli.py saved
   python3 scripts/adb_bridge_cli.py pair 192.168.8.105:37123 123456
   python3 scripts/adb_bridge_cli.py connect 192.168.8.105:5555
   python3 scripts/adb_bridge_cli.py reconnect 192.168.8.105:5555
   python3 scripts/adb_bridge_cli.py prune-offline
   ```
3. **Inspect UI before acting** (prefer fast structured `ui-tree`, fall back to `screenshot` for custom views/games):
   ```bash
   python3 scripts/adb_bridge_cli.py ui-tree <serial>
   python3 scripts/adb_bridge_cli.py screenshot <serial> --out /tmp/adb_bridge_screen.png
   ```
   Then view `/tmp/adb_bridge_screen.png` with your file/image reading tool if visual verification is needed.
4. **Interact or run ADB operations**:
   ```bash
   python3 scripts/adb_bridge_cli.py input <serial> tap --x 540 --y 1200
   python3 scripts/adb_bridge_cli.py input <serial> swipe --x 540 --y 1800 --x2 540 --y2 600 --duration 300
   python3 scripts/adb_bridge_cli.py input <serial> keyevent --key KEYCODE_HOME
   python3 scripts/adb_bridge_cli.py input <serial> text --text "hello"
   python3 scripts/adb_bridge_cli.py shell <serial> "dumpsys battery"
   python3 scripts/adb_bridge_cli.py install <serial> /path/to/app.apk
   python3 scripts/adb_bridge_cli.py logcat <serial> --lines 100 --filter AndroidRuntime
   ```

## Safety & Error Handling

- If the gateway returns `401 Unauthorized`, ask the user to verify or re-copy the Bearer Token from AdbBridge.
- If the gateway returns `403` with read-only notice, inform the user that AdbBridge is currently in Read-Only mode and write actions (`shell`, `input`, `install`, `enable-wireless`, `connect`) are blocked until they disable Read-Only mode on the tablet.
- Never hardcode or print the user's Bearer Token in persistent logs, docs, or commits.
- Always confirm destructive actions (e.g., uninstalling user apps, wiping data, rebooting a target device) with the user before running them.
