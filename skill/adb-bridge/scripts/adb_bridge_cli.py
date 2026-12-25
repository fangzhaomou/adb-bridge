#!/usr/bin/env python3
"""Zero-dependency CLI client for AdbBridge LAN HTTP Gateway."""

import argparse
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request


def get_config(args):
    url = (args.url or os.environ.get("ADB_BRIDGE_URL", "")).strip().rstrip("/")
    token = (args.token or os.environ.get("ADB_BRIDGE_TOKEN", "")).strip()
    if not url:
        sys.exit("Error: Missing gateway URL. Set ADB_BRIDGE_URL or pass --url http://<ip>:18686")
    if not token:
        sys.exit("Error: Missing Bearer token. Set ADB_BRIDGE_TOKEN or pass --token <token>")
    return url, token


def request(url, token, method="GET", path="", json_body=None, raw_bytes=None, timeout=30, expect_binary=False):
    full_url = f"{url}{path}"
    headers = {"Authorization": f"Bearer {token}"}
    data = None
    if json_body is not None:
        data = json.dumps(json_body).encode("utf-8")
        headers["Content-Type"] = "application/json"
    elif raw_bytes is not None:
        data = raw_bytes
        headers["Content-Type"] = "application/octet-stream"

    req = urllib.request.Request(full_url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            body = resp.read()
            if expect_binary:
                return resp.status, body
            return resp.status, json.loads(body.decode("utf-8"))
    except urllib.error.HTTPError as err:
        raw = err.read().decode("utf-8", errors="replace")
        try:
            parsed = json.loads(raw)
        except Exception:
            parsed = {"ok": False, "error": raw or str(err)}
        print(json.dumps(parsed, ensure_ascii=False, indent=2), file=sys.stderr)
        sys.exit(1)
    except Exception as ex:
        sys.exit(f"Request error: {ex}")


def print_json(obj):
    print(json.dumps(obj, ensure_ascii=False, indent=2))


def main():
    parser = argparse.ArgumentParser(description="AdbBridge remote ADB gateway client")
    parser.add_argument("--url", help="Gateway base URL (or ADB_BRIDGE_URL)")
    parser.add_argument("--token", help="Bearer token (or ADB_BRIDGE_TOKEN)")
    sub = parser.add_subparsers(dest="cmd", required=True)

    sub.add_parser("health", help="Check gateway health")

    p_dev = sub.add_parser("devices", help="List connected devices")
    p_dev.add_argument("--fast", action="store_true", help="Skip device property enrichment")

    sub.add_parser("mdns", help="Scan mDNS/NSD wireless ADB services")

    p_scan = sub.add_parser("scan", help="Scan LAN /24 subnet for open wireless ADB TCP port")
    p_scan.add_argument("--subnet", default="", help="Optional /24 prefix, e.g. 192.168.8 (auto-detected if omitted)")
    p_scan.add_argument("--port", type=int, default=5555, help="Target TCP port (default 5555)")

    sub.add_parser("saved", help="List saved/favorite wireless ADB endpoints")

    p_conn = sub.add_parser("connect", help="Connect wireless ADB device")
    p_conn.add_argument("address", help="IP or IP:PORT (defaults to :5555)")

    p_reconn = sub.add_parser("reconnect", help="Cleanly disconnect and reconnect a wireless ADB device")
    p_reconn.add_argument("address", help="IP or IP:PORT")

    sub.add_parser("prune-offline", help="Disconnect all offline wireless ADB devices")

    p_disc = sub.add_parser("disconnect", help="Disconnect wireless ADB device")
    p_disc.add_argument("address", nargs="?", default="", help="IP:PORT (omit to disconnect all)")

    p_pair = sub.add_parser("pair", help="Pair Android 11+ wireless debugging")
    p_pair.add_argument("address", help="IP:PAIR_PORT")
    p_pair.add_argument("code", help="6-digit pairing code")

    p_wl = sub.add_parser("enable-wireless", help="Switch USB device to wireless ADB (tcpip + connect)")
    p_wl.add_argument("serial", help="USB device serial")
    p_wl.add_argument("--port", type=int, default=5555, help="TCP port (default 5555)")

    p_sh = sub.add_parser("shell", help="Run adb shell command on target device")
    p_sh.add_argument("serial", help="Target device serial")
    p_sh.add_argument("command", help="Shell command to execute")
    p_sh.add_argument("--timeout", type=int, default=15, help="Command timeout seconds")

    p_shot = sub.add_parser("screenshot", help="Capture target device screen PNG")
    p_shot.add_argument("serial", help="Target device serial")
    p_shot.add_argument("--out", required=True, help="Local output PNG path")

    p_ui = sub.add_parser("ui-tree", help="Dump structured UI tree of target device")
    p_ui.add_argument("serial", help="Target device serial")

    p_in = sub.add_parser("input", help="Send input event (tap/swipe/keyevent/text)")
    p_in.add_argument("serial", help="Target device serial")
    p_in.add_argument("action", choices=["tap", "swipe", "keyevent", "text"])
    p_in.add_argument("--x", type=int)
    p_in.add_argument("--y", type=int)
    p_in.add_argument("--x2", type=int)
    p_in.add_argument("--y2", type=int)
    p_in.add_argument("--duration", type=int, default=300)
    p_in.add_argument("--key")
    p_in.add_argument("--text")

    p_inst = sub.add_parser("install", help="Upload and install local APK onto target device")
    p_inst.add_argument("serial", help="Target device serial")
    p_inst.add_argument("apk_path", help="Local APK path")

    p_log = sub.add_parser("logcat", help="Read target device logcat")
    p_log.add_argument("serial", help="Target device serial")
    p_log.add_argument("--lines", type=int, default=120)
    p_log.add_argument("--filter", default="")

    args = parser.parse_args()
    url, token = get_config(args)

    if args.cmd == "health":
        _, data = request(url, token, "GET", "/api/v1/health")
        print_json(data)
    elif args.cmd == "devices":
        q = "?enrich=false" if args.fast else ""
        _, data = request(url, token, "GET", f"/api/v1/devices{q}")
        print_json(data)
    elif args.cmd == "mdns":
        _, data = request(url, token, "GET", "/api/v1/mdns")
        print_json(data)
    elif args.cmd == "scan":
        _, data = request(url, token, "POST", "/api/v1/network/scan", {"subnet": args.subnet, "port": args.port}, timeout=20)
        print_json(data)
    elif args.cmd == "saved":
        _, data = request(url, token, "GET", "/api/v1/network/saved")
        print_json(data)
    elif args.cmd == "connect":
        _, data = request(url, token, "POST", "/api/v1/devices/connect", {"address": args.address})
        print_json(data)
    elif args.cmd == "reconnect":
        _, data = request(url, token, "POST", "/api/v1/devices/reconnect", {"address": args.address})
        print_json(data)
    elif args.cmd == "prune-offline":
        _, data = request(url, token, "POST", "/api/v1/devices/prune-offline", {})
        print_json(data)
    elif args.cmd == "disconnect":
        _, data = request(url, token, "POST", "/api/v1/devices/disconnect", {"address": args.address})
        print_json(data)
    elif args.cmd == "pair":
        _, data = request(url, token, "POST", "/api/v1/devices/pair", {"address": args.address, "code": args.code})
        print_json(data)
    elif args.cmd == "enable-wireless":
        s = urllib.parse.quote(args.serial, safe="")
        _, data = request(url, token, "POST", f"/api/v1/devices/{s}/enable-wireless", {"port": args.port}, timeout=35)
        print_json(data)
    elif args.cmd == "shell":
        s = urllib.parse.quote(args.serial, safe="")
        _, data = request(url, token, "POST", f"/api/v1/devices/{s}/shell", {"command": args.command, "timeoutSec": args.timeout}, timeout=args.timeout + 10)
        print_json(data)
    elif args.cmd == "screenshot":
        s = urllib.parse.quote(args.serial, safe="")
        _, png = request(url, token, "GET", f"/api/v1/devices/{s}/screenshot", expect_binary=True, timeout=30)
        with open(args.out, "wb") as f:
            f.write(png)
        print_json({"ok": True, "saved": args.out, "bytes": len(png)})
    elif args.cmd == "ui-tree":
        s = urllib.parse.quote(args.serial, safe="")
        _, data = request(url, token, "GET", f"/api/v1/devices/{s}/ui-tree", timeout=30)
        print_json(data)
    elif args.cmd == "input":
        s = urllib.parse.quote(args.serial, safe="")
        payload = {"action": args.action}
        if args.x is not None:
            payload["x"] = args.x
        if args.y is not None:
            payload["y"] = args.y
        if args.x2 is not None:
            payload["x2"] = args.x2
        if args.y2 is not None:
            payload["y2"] = args.y2
        if args.action == "swipe":
            payload["durationMs"] = args.duration
        if args.key:
            payload["key"] = args.key
        if args.text is not None:
            payload["text"] = args.text
        _, data = request(url, token, "POST", f"/api/v1/devices/{s}/input", payload)
        print_json(data)
    elif args.cmd == "install":
        if not os.path.isfile(args.apk_path):
            sys.exit(f"Error: APK not found: {args.apk_path}")
        with open(args.apk_path, "rb") as f:
            raw = f.read()
        s = urllib.parse.quote(args.serial, safe="")
        _, data = request(url, token, "POST", f"/api/v1/devices/{s}/install", raw_bytes=raw, timeout=90)
        print_json(data)
    elif args.cmd == "logcat":
        s = urllib.parse.quote(args.serial, safe="")
        q = urllib.parse.urlencode({"lines": args.lines, "filter": args.filter})
        _, data = request(url, token, "GET", f"/api/v1/devices/{s}/logcat?{q}")
        print_json(data)


if __name__ == "__main__":
    main()
