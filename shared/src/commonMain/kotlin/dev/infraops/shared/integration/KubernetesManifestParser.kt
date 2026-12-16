package dev.infraops.shared.integration

import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlNull
import com.charleskorn.kaml.YamlScalar
import com.charleskorn.kaml.YamlTaggedNode
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Parsed Kubernetes manifest data that is safe to show in a local review before
 * a connection or API request is involved. [body] can be sent in a `documents`
 * action parameter; [source] can instead be sent as the `manifest` text value.
 */
data class KubernetesManifestDocument(
    val number: Int,
    val apiVersion: String,
    val kind: String,
    val namespace: String?,
    val explicitNamespace: Boolean,
    val name: String,
    val body: JsonObject,
)

data class KubernetesManifestParseResult(
    val documents: List<KubernetesManifestDocument>,
    val errors: List<String>,
) {
    val isValid: Boolean get() = documents.isNotEmpty() && errors.isEmpty()

    /** Ready-to-use payload for `PanelAction.parameters["documents"]`. */
    val actionDocuments: JsonArray get() = JsonArray(documents.map { it.body })

    /** A concise summary suitable for an apply review screen. */
    fun previewLines(): List<String> = documents.map { document ->
        val namespace = when {
            document.explicitNamespace -> "namespace=${document.namespace}"
            document.namespace != null -> "namespace=${document.namespace} (default if namespaced)"
            else -> "namespace=server default or cluster-scoped"
        }
        "${document.number}. ${document.apiVersion} ${document.kind} ${document.name} · $namespace"
    }
}

/**
 * YAML/JSON parser shared by the UI preview and live Kubernetes adapter. It
 * handles YAML document separators, JSON documents, and Kubernetes `List`
 * objects. It intentionally reports malformed documents without discarding
 * summaries parsed from other documents; callers must check [isValid] before
 * applying anything.
 */
object KubernetesManifestParser {
    private const val MAX_SOURCE_CHARACTERS = 1_000_000
    private const val MAX_DOCUMENTS = 100

    private val documentBoundary = Regex("(?m)^(?:---|\\.\\.\\.)[\\t ]*(?:#.*)?$")
    private val json = Json

    fun parse(source: String, defaultNamespace: String = "default"): KubernetesManifestParseResult {
        val errors = mutableListOf<String>()
        val documents = mutableListOf<KubernetesManifestDocument>()

        if (source.isBlank()) return KubernetesManifestParseResult(emptyList(), listOf("Manifest input is empty"))
        if (source.length > MAX_SOURCE_CHARACTERS) {
            return KubernetesManifestParseResult(emptyList(), listOf("Manifest input exceeds $MAX_SOURCE_CHARACTERS characters"))
        }
        if (defaultNamespace.isNotBlank() && !isSafeManifestSegment(defaultNamespace)) {
            errors += "Default namespace is invalid"
        }

        val chunks = source.split(documentBoundary).filterNot { chunk ->
            chunk.isBlank() || chunk.lines().all { line -> line.isBlank() || line.trimStart().startsWith('#') }
        }
        if (chunks.isEmpty()) return KubernetesManifestParseResult(emptyList(), listOf("Manifest input has no YAML documents"))

        if (chunks.size > MAX_DOCUMENTS) {
            return KubernetesManifestParseResult(emptyList(), listOf("Apply at most $MAX_DOCUMENTS manifest documents at a time"))
        }

        chunks.forEachIndexed { index, chunk ->
            val inputDocumentNumber = index + 1
            val root = try {
                parseYamlOrJsonDocument(chunk)
            } catch (error: Throwable) {
                errors += "Document $inputDocumentNumber: ${error.message ?: "invalid YAML or JSON"}"
                return@forEachIndexed
            }
            val candidates = when (root) {
                is JsonObject -> {
                    if (root.stringValue("kind") == "List") {
                        val items = root["items"] as? JsonArray
                        if (items == null) {
                            errors += "Document $inputDocumentNumber: kind List must have an items array"
                            emptyList()
                        } else items.toList()
                    } else listOf(root)
                }
                is JsonArray -> root.toList()
                else -> {
                    errors += "Document $inputDocumentNumber: expected a Kubernetes object or List"
                    emptyList()
                }
            }

            candidates.forEach { candidate ->
                val nextNumber = documents.size + 1
                val objectValue = candidate as? JsonObject
                if (objectValue == null) {
                    errors += "Document $inputDocumentNumber: item ${nextNumber} is not an object"
                    return@forEach
                }
                if (documents.size >= MAX_DOCUMENTS) {
                    if ("Apply at most $MAX_DOCUMENTS manifest resources at a time" !in errors) {
                        errors += "Apply at most $MAX_DOCUMENTS manifest resources at a time"
                    }
                    return@forEach
                }
                val apiVersion = objectValue.stringValue("apiVersion")
                val kind = objectValue.stringValue("kind")
                val metadata = objectValue["metadata"] as? JsonObject
                val name = metadata?.stringValue("name")
                val namespace = metadata?.stringValue("namespace")

                when {
                    apiVersion.isNullOrBlank() -> errors += "Document $inputDocumentNumber: apiVersion is required"
                    kind.isNullOrBlank() -> errors += "Document $inputDocumentNumber: kind is required"
                    metadata == null -> errors += "Document $inputDocumentNumber: metadata must be an object"
                    name.isNullOrBlank() -> errors += "Document $inputDocumentNumber: metadata.name is required"
                    !isSafeManifestSegment(name) -> errors += "Document $inputDocumentNumber: metadata.name is invalid"
                    namespace != null && !isSafeManifestSegment(namespace) -> errors += "Document $inputDocumentNumber: metadata.namespace is invalid"
                    else -> documents += KubernetesManifestDocument(
                        number = nextNumber,
                        apiVersion = apiVersion,
                        kind = kind,
                        namespace = namespace ?: defaultNamespace.takeIf { it.isNotBlank() },
                        explicitNamespace = namespace != null,
                        name = name,
                        body = objectValue,
                    )
                }
            }
        }

        if (documents.isEmpty() && errors.isEmpty()) errors += "No Kubernetes resources were found"
        return KubernetesManifestParseResult(documents, errors)
    }

    private fun parseYamlOrJsonDocument(source: String): JsonElement {
        val trimmed = source.trim()
        if (trimmed.startsWith('{') || trimmed.startsWith('[')) {
            try {
                return json.parseToJsonElement(trimmed)
            } catch (_: Throwable) {
                // YAML flow collections may start with the same characters but
                // omit JSON quotes. Let the YAML parser validate those below.
            }
        }
        val yamlNode = Yaml.default.decodeFromString<YamlNode>(source)
        return yamlNode.toJsonElement(source)
    }

    private fun YamlNode.toJsonElement(source: String): JsonElement = when (this) {
        is YamlMap -> JsonObject(entries.entries.associate { (key, value) ->
            key.content to value.toJsonElement(source)
        })
        is YamlList -> JsonArray(items.map { it.toJsonElement(source) })
        is YamlNull -> JsonNull
        is YamlScalar -> scalarToJson(source)
        is YamlTaggedNode -> taggedToJson()
    }

    private fun YamlTaggedNode.taggedToJson(): JsonElement {
        val scalar = innerNode as? YamlScalar
        val normalizedTag = tag.removePrefix("tag:yaml.org,2002:").removePrefix("!!")
        if (normalizedTag == "str") {
            return JsonPrimitive(scalar?.content ?: throw IllegalArgumentException("Explicit YAML string tag '$tag' must tag a scalar"))
        }
        if (normalizedTag == "null") return JsonNull
        if (scalar == null) {
            throw IllegalArgumentException("Explicit YAML tag '$tag' is not supported on an object or list")
        }
        return when (normalizedTag) {
            "bool" -> scalar.content.lowercase().toBooleanStrictOrNull()?.let { JsonPrimitive(it) }
                ?: throw IllegalArgumentException("Explicit YAML boolean '${scalar.content}' is invalid")
            "int" -> scalar.asJsonInteger()
            "float" -> scalar.asJsonFloat()
            else -> throw IllegalArgumentException("Explicit YAML tag '$tag' is not supported")
        }
    }

    private fun YamlScalar.scalarToJson(source: String): JsonElement {
        val sourceLine = source.lines().getOrNull(location.line - 1).orEmpty()
        val firstCharacter = scalarSourceStart(sourceLine, (location.column - 1).coerceAtLeast(0))
        // Kaml retains scalar content but not its quoting style. Consult the
        // original source at the parser location to keep quoted booleans and
        // numbers as strings, as Kubernetes YAML decoding expects.
        if ('\n' in content || '\r' in content || firstCharacter == '\'' || firstCharacter == '"' || firstCharacter == '|' || firstCharacter == '>') {
            return JsonPrimitive(content)
        }
        when (content) {
            "true", "True", "TRUE", "yes", "Yes", "YES", "on", "On", "ON" -> return JsonPrimitive(true)
            "false", "False", "FALSE", "no", "No", "NO", "off", "Off", "OFF" -> return JsonPrimitive(false)
        }
        if (content.lowercase() in setOf(".nan", ".inf", "+.inf", "-.inf")) {
            throw IllegalArgumentException("YAML NaN and infinity values cannot be sent to the Kubernetes JSON API")
        }
        return when {
            content.matches(Regex("[-+]?(?:0|[1-9][0-9_]*|0[0-7_]+|0[xX][0-9a-fA-F_]+|0[oO][0-7_]+|0[bB][01_]+)")) -> asJsonInteger()
            content.matches(Regex("[-+]?(?:(?:[0-9][0-9_]*)?\\.[0-9_]+|[0-9][0-9_]*\\.?[0-9_]*(?:[eE][-+]?[0-9]+)|[0-9][0-9_]*\\.[0-9_]*)(?:[eE][-+]?[0-9]+)?")) -> asJsonFloat()
            else -> JsonPrimitive(content)
        }
    }

    private fun scalarSourceStart(line: String, initial: Int): Char? {
        var index = initial
        while (index < line.length && line[index].isWhitespace()) index++
        // A scalar may have an anchor or tag property before its value. Skip
        // these tokens so quoted and block scalars keep their string type.
        while (index < line.length && (line[index] == '&' || line[index] == '!')) {
            while (index < line.length && !line[index].isWhitespace()) index++
            while (index < line.length && line[index].isWhitespace()) index++
        }
        return line.getOrNull(index)
    }

    private fun YamlScalar.asJsonInteger(): JsonElement {
        val normalized = content.replace("_", "")
        val negative = normalized.startsWith('-')
        val signless = normalized.removePrefix("-").removePrefix("+")
        val digits = when {
            signless.startsWith("0x", ignoreCase = true) || signless.startsWith("0o", ignoreCase = true) || signless.startsWith("0b", ignoreCase = true) -> signless.drop(2)
            signless.length > 1 && signless.startsWith('0') && signless.all { it in '0'..'7' } -> signless.drop(1)
            else -> null
        }
        val integer = when {
            signless.startsWith("0x", ignoreCase = true) -> (if (negative) "-$digits" else digits)?.toLongOrNull(radix = 16)
            signless.startsWith("0b", ignoreCase = true) -> (if (negative) "-$digits" else digits)?.toLongOrNull(radix = 2)
            signless.startsWith("0o", ignoreCase = true) || (signless.length > 1 && signless.startsWith('0') && signless.all { it in '0'..'7' }) ->
                (if (negative) "-$digits" else digits)?.toLongOrNull(radix = 8)
            else -> normalized.toLongOrNull()
        } ?: throw IllegalArgumentException("YAML integer '$content' is outside the supported 64-bit range")
        return JsonPrimitive(integer)
    }

    private fun YamlScalar.asJsonFloat(): JsonElement {
        val number = content.replace("_", "").toDoubleOrNull()
            ?: throw IllegalArgumentException("YAML number '$content' is invalid")
        if (!number.isFinite()) throw IllegalArgumentException("YAML NaN and infinity values cannot be sent to the Kubernetes JSON API")
        return JsonPrimitive(number)
    }

    private fun JsonObject.stringValue(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}

private fun isSafeManifestSegment(value: String): Boolean =
    value.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,252}")) && value != "." && value != ".."
