package dev.adbbridge.app.data.parser

import dev.adbbridge.app.data.model.AdbDeviceInfo
import dev.adbbridge.app.data.model.InstalledAppInfo
import dev.adbbridge.app.data.model.MdnsServiceInfo
import dev.adbbridge.app.data.model.RemoteFileEntry
import dev.adbbridge.app.data.model.UiNodeInfo
import java.nio.charset.StandardCharsets
import java.util.Base64

object AdbParsers {

    private val SERIAL_REGEX = Regex("""^[A-Za-z0-9._:\-\[\]]{2,128}$""")
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val ADDRESS_REGEX = Regex("""^(?:\[[0-9A-Fa-f:.%]+\]|[A-Za-z0-9.\-]+):\d{1,5}$""")
    private val HOST_ONLY_REGEX = Regex("""^[A-Za-z0-9.\-]+$""")
    private val PAIR_CODE_REGEX = Regex("""^\d{4,12}$""")
    private val KEYEVENT_REGEX = Regex("""^[A-Z0-9_]{1,48}$""")
    private val PACKAGE_NAME_REGEX = Regex("""^[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+$""")
    private val LS_LINE_REGEX = Regex(
        """^([dlcbps\-][rwxstST\-]{9}[+@.]?)\s+(?:\d+\s+)??\S+\s+\S+\s+(?:(\d+)\s+|\d+,\s*\d+\s+)?(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}|[A-Za-z]{3}\s+\d{1,2}\s+(?:\d{2}:\d{2}|\d{4}))\s+(.+)$"""
    )
    private val PROTECTED_DELETE_PATHS = setOf(
        "/", "/system", "/vendor", "/product", "/data", "/data/local", "/data/local/tmp",
        "/sdcard", "/storage", "/storage/emulated", "/storage/emulated/0",
        "/storage/self", "/storage/self/primary", "/proc", "/dev", "/sys", "/apex", "/etc"
    )
    private val IPV4_CIDR_REGEX = Regex("""inet\s+(\d{1,3}(?:\.\d{1,3}){3})/\d+""")
    private val IP_ROUTE_SRC_REGEX = Regex("""\bsrc\s+(\d{1,3}(?:\.\d{1,3}){3})\b""")
    private val BOUNDS_REGEX = Regex("""\[(\d+),(\d+)]\[(\d+),(\d+)]""")
    private val BATTERY_LEVEL_REGEX = Regex("""\blevel:\s*(\d+)""")
    private val PHYSICAL_SIZE_REGEX = Regex("""Physical size:\s*(\d+x\d+)""")
    private val OVERRIDE_SIZE_REGEX = Regex("""Override size:\s*(\d+x\d+)""")
    private val XML_NODE_REGEX = Regex("""<node\s+([^>]+)/?>""")
    private val XML_ATTR_REGEX = Regex("""([a-zA-Z0-9_-]+)="([^"]*)"""")

    fun isValidSerial(serial: String): Boolean = SERIAL_REGEX.matches(serial.trim())

    fun isValidAddress(address: String): Boolean {
        val trimmed = address.trim()
        if (!ADDRESS_REGEX.matches(trimmed)) return false
        val port = trimmed.substringAfterLast(':').toIntOrNull() ?: return false
        return port in 1..65535
    }

    /**
     * Normalizes user-entered wireless ADB addresses:
     * - Strips pasted prefixes like `adb connect` / `adb pair`
     * - Replaces Chinese full-width colon `：` with `:`
     * - Accepts `IP PORT` (space-separated)
     * - Appends `:$defaultPort` when only IP/hostname is provided
     * Returns empty string when invalid.
     */
    fun normalizeWirelessAddress(raw: String, defaultPort: Int = 5555): String {
        val cleaned = raw.trim()
            .replace('：', ':')
            .replace(Regex("""^(?:adb\s+)?(?:connect|disconnect|pair)\s+""", RegexOption.IGNORE_CASE), "")
            .trim()
        if (cleaned.isEmpty()) return ""

        val safePort = defaultPort.coerceIn(1, 65535)
        val tokens = cleaned.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        val candidate = when {
            tokens.size == 2 && tokens[1].all(Char::isDigit) -> "${tokens[0]}:${tokens[1]}"
            tokens.size == 1 -> {
                val single = tokens[0]
                if (single.contains(':')) {
                    single
                } else if (HOST_ONLY_REGEX.matches(single)) {
                    "$single:$safePort"
                } else {
                    ""
                }
            }
            else -> ""
        }
        return if (isValidAddress(candidate)) candidate else ""
    }

    /**
     * Parses pasted `adb pair IP:PORT CODE` or `IP:PORT CODE` strings.
     */
    fun parsePairCommand(raw: String): Pair<String, String>? {
        val cleaned = raw.trim()
            .replace('：', ':')
            .replace(Regex("""^(?:adb\s+)?pair\s+""", RegexOption.IGNORE_CASE), "")
            .trim()
        val parts = cleaned.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        if (parts.size != 2) return null
        val addr = parts[0]
        val code = parts[1]
        if (!isValidAddress(addr) || !isValidPairCode(code)) return null
        return addr to code
    }

    fun extractSubnetPrefix(ipv4: String): String {
        val parts = ipv4.trim().split('.')
        if (parts.size != 4) return ""
        val octets = parts.map { it.toIntOrNull() ?: return "" }
        if (octets.any { it !in 0..255 }) return ""
        return "${octets[0]}.${octets[1]}.${octets[2]}"
    }

    fun isValidSubnetPrefix(prefix: String): Boolean {
        val parts = prefix.trim().removeSuffix(".").split('.')
        if (parts.size != 3) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        return isPrivateLanAddress("${octets[0]}.${octets[1]}.${octets[2]}.1")
    }

    fun parseLocalAdbTcpPort(raw: String): Int? {
        val port = raw.trim().toIntOrNull() ?: return null
        return port.takeIf { it in 1024..65535 }
    }

    fun isValidPairCode(code: String): Boolean = PAIR_CODE_REGEX.matches(code.trim())

    fun isValidKeyevent(key: String): Boolean = KEYEVENT_REGEX.matches(key.trim())

    fun isValidPackageName(pkg: String): Boolean {
        val clean = pkg.trim()
        return clean.length in 3..160 && PACKAGE_NAME_REGEX.matches(clean)
    }

    fun isValidFileName(name: String): Boolean {
        val clean = name.trim()
        return clean.isNotEmpty() &&
            clean != "." &&
            clean != ".." &&
            !clean.contains('/') &&
            !clean.contains('\u0000') &&
            !clean.contains('\n') &&
            !clean.contains('\r')
    }

    fun normalizeRemotePath(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "/"
        val stack = ArrayDeque<String>()
        trimmed.split('/').forEach { seg ->
            when {
                seg.isEmpty() || seg == "." -> Unit
                seg == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(seg)
            }
        }
        return if (stack.isEmpty()) "/" else "/" + stack.joinToString("/")
    }

    fun parentRemotePath(path: String): String {
        val norm = normalizeRemotePath(path)
        if (norm == "/") return "/"
        val idx = norm.lastIndexOf('/')
        return if (idx <= 0) "/" else norm.substring(0, idx)
    }

    fun joinRemotePath(dir: String, name: String): String {
        val normDir = normalizeRemotePath(dir)
        val cleanName = name.trim().trimStart('/')
        if (cleanName.isEmpty()) return normDir
        return if (normDir == "/") "/$cleanName" else "$normDir/$cleanName"
    }

    fun isProtectedDeletePath(path: String): Boolean {
        val norm = normalizeRemotePath(path)
        return norm in PROTECTED_DELETE_PATHS
    }

    /**
     * Parses combined `pm list packages -3 -f` and `pm list packages -s -f` output marked with
     * `===3===` and `===S===` section dividers. Safely handles Android 11+ base64 APK paths
     * containing `==` by splitting package name via `substringAfterLast('=')`.
     */
    fun parseInstalledApps(rawOutput: String): List<InstalledAppInfo> {
        var currentIsSystem = false
        val byPkg = LinkedHashMap<String, InstalledAppInfo>()
        rawOutput.lineSequence().forEach { raw ->
            val line = raw.trimEnd('\r').trim()
            when {
                line.isEmpty() -> return@forEach
                line == "===3===" -> {
                    currentIsSystem = false
                    return@forEach
                }
                line == "===S===" -> {
                    currentIsSystem = true
                    return@forEach
                }
                !line.startsWith("package:") -> return@forEach
            }
            val body = line.removePrefix("package:")
            val eqIdx = body.lastIndexOf('=')
            val (apkPath, pkg) = if (eqIdx > 0) {
                body.substring(0, eqIdx).trim() to body.substring(eqIdx + 1).trim()
            } else {
                "" to body.trim()
            }
            if (!isValidPackageName(pkg)) return@forEach
            // Prefer user-app marker if same package appears in both lists
            val existing = byPkg[pkg]
            if (existing == null || (existing.isSystem && !currentIsSystem)) {
                byPkg[pkg] = InstalledAppInfo(
                    packageName = pkg,
                    isSystem = currentIsSystem,
                    apkPath = apkPath
                )
            }
        }
        return byPkg.values.sortedWith(
            compareBy<InstalledAppInfo> { it.isSystem }
                .thenBy { it.packageName.lowercase() }
        )
    }

    /**
     * Parses `AppMetaMain list` output (`APP\t<pkg>\t<isSys:0|1>\t<verCode>\t<verNameB64>\t<labelB64>\t<apkPathB64>`).
     * Ignores unrelated log noise emitted by Android runtime/binder on stdout.
     */
    fun parseAppMetaList(rawOutput: String): List<InstalledAppInfo> {
        val byPkg = LinkedHashMap<String, InstalledAppInfo>()
        rawOutput.lineSequence().forEach { raw ->
            val line = raw.trimEnd('\r')
            if (!line.startsWith("APP\t")) return@forEach
            val parts = line.split('\t')
            if (parts.size < 7) return@forEach
            val pkg = parts[1].trim()
            if (!isValidPackageName(pkg)) return@forEach
            val isSystem = parts[2].trim() == "1"
            val versionCode = parts[3].trim().toLongOrNull() ?: 0L
            val versionName = decodeBase64Utf8(parts[4].trim())
            val appLabel = decodeBase64Utf8(parts[5].trim())
            val apkPath = decodeBase64Utf8(parts[6].trim())
            byPkg[pkg] = InstalledAppInfo(
                packageName = pkg,
                isSystem = isSystem,
                apkPath = apkPath,
                appLabel = appLabel,
                versionName = versionName,
                versionCode = versionCode
            )
        }
        return byPkg.values.sortedWith(
            compareBy<InstalledAppInfo> { it.isSystem }
                .thenBy { it.displayTitle.lowercase() }
                .thenBy { it.packageName.lowercase() }
        )
    }

    /**
     * Parses `AppMetaMain icons` output (`ICON\t<pkg>\t<base64WebpOrPng>`).
     */
    fun parseAppMetaIcons(rawOutput: String): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        val decoder = Base64.getDecoder()
        rawOutput.lineSequence().forEach { raw ->
            val line = raw.trimEnd('\r')
            if (!line.startsWith("ICON\t")) return@forEach
            val parts = line.split('\t')
            if (parts.size < 3) return@forEach
            val pkg = parts[1].trim()
            val b64 = parts[2].trim()
            if (!isValidPackageName(pkg) || b64.isEmpty()) return@forEach
            runCatching { decoder.decode(b64) }.getOrNull()?.let { bytes ->
                if (bytes.size >= 16) result[pkg] = bytes
            }
        }
        return result
    }

    private fun decodeBase64Utf8(encoded: String): String {
        if (encoded.isEmpty()) return ""
        return runCatching {
            String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8)
        }.getOrDefault("")
    }

    /**
     * Parses `ls -la` output from Toybox, Toolbox, BusyBox, or GNU `ls`.
     * Preserves filenames with spaces, extracts symlink targets, skips `.` / `..` / `total`,
     * and sorts directories & symlinks first, then files alphabetically.
     */
    fun parseLsLaOutput(rawOutput: String, parentDir: String): List<RemoteFileEntry> {
        val normParent = normalizeRemotePath(parentDir)
        val entries = mutableListOf<RemoteFileEntry>()
        rawOutput.lineSequence().forEach { raw ->
            val line = raw.trimEnd('\r')
            if (line.isBlank() || line.startsWith("total ")) return@forEach
            val match = LS_LINE_REGEX.matchEntire(line) ?: return@forEach
            val perms = match.groupValues[1]
            val sizeBytes = match.groupValues[2].toLongOrNull() ?: 0L
            val modified = match.groupValues[3]
            val rawName = match.groupValues[4]

            val isSymlink = perms.startsWith('l')
            val isDir = perms.startsWith('d')
            val (name, symlinkTarget) = if (isSymlink && rawName.contains(" -> ")) {
                rawName.substringBefore(" -> ") to rawName.substringAfter(" -> ")
            } else {
                rawName to ""
            }
            if (name.isEmpty() || name == "." || name == "..") return@forEach

            entries += RemoteFileEntry(
                name = name,
                fullPath = joinRemotePath(normParent, name),
                isDirectory = isDir,
                isSymlink = isSymlink,
                symlinkTarget = symlinkTarget,
                sizeBytes = sizeBytes,
                modifiedText = modified,
                permissions = perms
            )
        }
        return entries.sortedWith(
            compareByDescending<RemoteFileEntry> { it.isDirectory }
                .thenByDescending { it.isSymlink }
                .thenBy { it.name.lowercase() }
        )
    }

    fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    fun isPrivateLanAddress(rawHost: String): Boolean {
        val host = rawHost.trim()
            .removePrefix("[")
            .removeSuffix("]")
            .removePrefix("::ffff:")
            .substringBefore('%')

        if (host == "localhost" || host == "::1" || host == "0:0:0:0:0:0:0:1") return true
        val lower = host.lowercase()
        if (lower.startsWith("fe80:") || lower.startsWith("fc") || lower.startsWith("fd")) return true

        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false

        val (a, b) = octets[0] to octets[1]
        return a == 127 ||
            a == 10 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254)
    }

    fun parseDevicesList(rawOutput: String): List<AdbDeviceInfo> {
        val devices = mutableListOf<AdbDeviceInfo>()
        rawOutput.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() ||
                line.startsWith("List of devices") ||
                line.startsWith("*")
            ) {
                return@forEach
            }
            val tokens = line.split(WHITESPACE_REGEX)
            if (tokens.size < 2) return@forEach
            val serial = tokens[0]
            val state = tokens[1]
            if (state !in setOf("device", "offline", "unauthorized", "recovery", "sideload", "authorizing", "no")) {
                return@forEach
            }
            val props = mutableMapOf<String, String>()
            tokens.drop(2).forEach { token ->
                val idx = token.indexOf(':')
                if (idx > 0) {
                    props[token.substring(0, idx)] = token.substring(idx + 1)
                }
            }
            val isWifi = serial.contains(':') || serial.contains("._adb-tls-")
            val rawIp = if (serial.contains(':') && !serial.contains("._adb-tls-")) {
                serial.substringBeforeLast(':').removePrefix("[").removeSuffix("]")
            } else {
                ""
            }
            devices += AdbDeviceInfo(
                serial = serial,
                state = state,
                transport = if (isWifi) "wifi" else "usb",
                model = props["model"].orEmpty(),
                product = props["product"].orEmpty(),
                device = props["device"].orEmpty(),
                wifiIp = rawIp
            )
        }
        return devices
    }

    fun parseMdnsServices(rawOutput: String): List<MdnsServiceInfo> {
        val list = mutableListOf<MdnsServiceInfo>()
        rawOutput.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("List of") || line.startsWith("*")) return@forEach
            val parts = line.split(WHITESPACE_REGEX)
            if (parts.size >= 3 && parts[2].contains(':')) {
                list += MdnsServiceInfo(
                    instanceName = parts[0],
                    serviceType = parts[1].removeSuffix("."),
                    address = parts[2],
                    source = "adb"
                )
            }
        }
        return list
    }

    fun parseWifiIp(rawOutput: String): String {
        IPV4_CIDR_REGEX.findAll(rawOutput).forEach { match ->
            val ip = match.groupValues[1]
            if (!ip.startsWith("127.")) return ip
        }
        IP_ROUTE_SRC_REGEX.findAll(rawOutput).forEach { match ->
            val ip = match.groupValues[1]
            if (!ip.startsWith("127.")) return ip
        }
        return ""
    }

    fun parseBatteryLevel(rawOutput: String): Int? {
        return BATTERY_LEVEL_REGEX.find(rawOutput)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    fun parseScreenSize(rawOutput: String): String {
        return OVERRIDE_SIZE_REGEX.find(rawOutput)?.groupValues?.getOrNull(1)
            ?: PHYSICAL_SIZE_REGEX.find(rawOutput)?.groupValues?.getOrNull(1).orEmpty()
    }

    fun parseUiTreeXml(xml: String, maxNodes: Int = 200): List<UiNodeInfo> {
        val nodes = mutableListOf<UiNodeInfo>()
        var idx = 0
        for (match in XML_NODE_REGEX.findAll(xml)) {
            if (nodes.size >= maxNodes) break
            val attrBlock = match.groupValues[1]
            val attrs = mutableMapOf<String, String>()
            XML_ATTR_REGEX.findAll(attrBlock).forEach { m ->
                attrs[m.groupValues[1]] = decodeXmlEntities(m.groupValues[2])
            }
            val text = attrs["text"].orEmpty()
            val desc = attrs["content-desc"].orEmpty()
            val rid = attrs["resource-id"].orEmpty()
            val clickable = attrs["clickable"] == "true"
            val enabled = attrs["enabled"] != "false"
            val bounds = attrs["bounds"].orEmpty()

            if (text.isEmpty() && desc.isEmpty() && !clickable) continue
            val bMatch = BOUNDS_REGEX.find(bounds) ?: continue
            val x1 = bMatch.groupValues[1].toIntOrNull() ?: continue
            val y1 = bMatch.groupValues[2].toIntOrNull() ?: continue
            val x2 = bMatch.groupValues[3].toIntOrNull() ?: continue
            val y2 = bMatch.groupValues[4].toIntOrNull() ?: continue
            if (x2 <= x1 || y2 <= y1) continue

            nodes += UiNodeInfo(
                index = idx++,
                text = text,
                contentDesc = desc,
                resourceId = rid,
                className = attrs["class"].orEmpty().substringAfterLast('.'),
                clickable = clickable,
                enabled = enabled,
                bounds = bounds,
                centerX = (x1 + x2) / 2,
                centerY = (y1 + y2) / 2
            )
        }
        return nodes
    }

    private fun decodeXmlEntities(raw: String): String {
        return raw
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
    }
}
