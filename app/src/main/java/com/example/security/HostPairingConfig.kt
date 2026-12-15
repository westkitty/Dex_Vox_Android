package com.example.security

import java.net.URI
import java.net.URLDecoder

data class HostPairingConfig(
    val host: String,
    val port: Int = 4299,
    val hostFingerprint: String,
    val deviceId: String,
    val deviceName: String,
    val deviceToken: String
) {
    fun baseUrl(): String {
        val cleanHost = host.trim()
        val formattedHost = if (cleanHost.contains(":") && !cleanHost.startsWith("[")) {
            "[$cleanHost]"
        } else {
            cleanHost
        }
        return "https://$formattedHost:$port"
    }

    fun shortFingerprint(): String {
        val normalized = normalizeFingerprint(hostFingerprint)
        return if (normalized.length > 22) {
            normalized.take(15) + "…" + normalized.takeLast(6)
        } else {
            normalized
        }
    }

    companion object {
        private val SPKI_PIN_REGEX = Regex("^sha256/[A-Za-z0-9+/=]{43,44}$")

        fun normalizeFingerprint(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            return if (trimmed.startsWith("sha256/", ignoreCase = true)) {
                "sha256/" + trimmed.substring(7).trim()
            } else {
                "sha256/$trimmed"
            }
        }

        fun isValidFingerprint(raw: String): Boolean {
            return SPKI_PIN_REGEX.matches(normalizeFingerprint(raw))
        }

        fun isValidPort(port: Int): Boolean = port in 1..65535

        fun isValidHost(host: String): Boolean {
            val trimmed = host.trim()
            if (trimmed.isEmpty() || trimmed.contains("/") || trimmed.contains(" ") || trimmed.contains("@")) {
                return false
            }
            return trimmed != "0.0.0.0" && trimmed != "::"
        }

        fun isTailscaleOrPrivateHost(host: String): Boolean {
            val clean = host.trim().trim('[', ']').lowercase()
            if (clean.endsWith(".ts.net") || clean.endsWith(".local") || clean == "localhost" || clean == "127.0.0.1") {
                return true
            }
            if (clean.startsWith("fd") || clean.startsWith("fc")) return true // IPv6 ULA (Tailscale/WireGuard)
            val octets = clean.split(".")
            if (octets.size == 4) {
                val a = octets[0].toIntOrNull() ?: return false
                val b = octets[1].toIntOrNull() ?: return false
                val c = octets[2].toIntOrNull() ?: return false
                val d = octets[3].toIntOrNull() ?: return false
                if (a !in 0..255 || b !in 0..255 || c !in 0..255 || d !in 0..255) return false
                if (a == 100 && b in 64..127) return true // Tailscale CGNAT 100.64.0.0/10
                if (a == 10) return true
                if (a == 172 && b in 16..31) return true
                if (a == 192 && b == 168) return true
                if (a == 127) return true
            }
            return false
        }

        /**
         * Parses a pairing bundle pasted from Big Mac's `dex_vox_bridge.py pair` output
         * (either JSON or a `dexvox://pair?...` URI).
         */
        fun parsePairingBundle(raw: String): Result<HostPairingConfig> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                return Result.failure(IllegalArgumentException("Pairing bundle is empty."))
            }
            return runCatching {
                if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                    val fields = parseFlatJsonObject(trimmed)
                    val host = fields["host"].orEmpty().trim()
                    val port = fields["port"]?.toIntOrNull() ?: 4299
                    val fingerprint = normalizeFingerprint(fields["fingerprint"].orEmpty())
                    val deviceId = fields["device_id"].orEmpty().trim()
                    val deviceName = fields["device_name"].orEmpty().trim().ifBlank { "Galaxy Device" }
                    val token = fields["token"].orEmpty().trim()
                    validateAndBuild(host, port, fingerprint, deviceId, deviceName, token)
                } else if (trimmed.startsWith("dexvox://", ignoreCase = true)) {
                    val uri = URI(trimmed)
                    val params = parseQueryParams(uri.rawQuery.orEmpty())
                    val host = params["host"].orEmpty().trim()
                    val port = params["port"]?.toIntOrNull() ?: 4299
                    val fingerprint = normalizeFingerprint(params["fingerprint"].orEmpty())
                    val deviceId = params["device_id"].orEmpty().trim()
                    val deviceName = params["device_name"].orEmpty().ifBlank { "Galaxy Device" }
                    val token = params["token"].orEmpty().trim()
                    validateAndBuild(host, port, fingerprint, deviceId, deviceName, token)
                } else {
                    throw IllegalArgumentException("Paste the JSON bundle printed by dex_vox_bridge.py pair.")
                }
            }
        }

        private fun parseFlatJsonObject(json: String): Map<String, String> {
            val out = mutableMapOf<String, String>()
            val regex = Regex("\"([a-zA-Z0-9_]+)\"\\s*:\\s*(?:\"((?:\\\\.|[^\"\\\\])*)\"|(-?\\d+))")
            for (match in regex.findAll(json)) {
                val key = match.groupValues[1]
                val strVal = match.groups[2]?.value
                val numVal = match.groups[3]?.value
                out[key] = if (strVal != null) {
                    strVal.replace("\\\"", "\"").replace("\\\\", "\\").replace("\\/", "/")
                } else {
                    numVal.orEmpty()
                }
            }
            return out
        }

        private fun parseQueryParams(rawQuery: String): Map<String, String> {
            if (rawQuery.isBlank()) return emptyMap()
            return rawQuery.split("&")
                .mapNotNull { part ->
                    val idx = part.indexOf('=')
                    if (idx <= 0) null else {
                        val k = URLDecoder.decode(part.substring(0, idx), "UTF-8")
                        val v = URLDecoder.decode(part.substring(idx + 1), "UTF-8")
                        k to v
                    }
                }
                .toMap()
        }

        fun validateAndBuild(
            host: String,
            port: Int,
            fingerprint: String,
            deviceId: String,
            deviceName: String,
            token: String
        ): HostPairingConfig {
            val cleanHost = host.trim()
            val cleanPin = normalizeFingerprint(fingerprint)
            val cleanToken = token.trim()
            require(isValidHost(cleanHost)) { "Enter Big Mac's private Tailscale or WireGuard IP/hostname." }
            require(isValidPort(port)) { "Bridge port must be between 1 and 65535." }
            require(isValidFingerprint(cleanPin)) { "Host identity must be a valid sha256/<base64> SPKI pin." }
            require(cleanToken.length >= 16) { "Enter the revocable device token generated on Big Mac." }
            return HostPairingConfig(
                host = cleanHost,
                port = port,
                hostFingerprint = cleanPin,
                deviceId = deviceId.ifBlank { "manual-device" },
                deviceName = deviceName.ifBlank { "Galaxy Device" },
                deviceToken = cleanToken
            )
        }
    }
}
