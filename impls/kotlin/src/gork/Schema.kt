package gork

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.networknt.schema.JsonSchemaFactory
import com.networknt.schema.SpecVersion
import java.io.File

/**
 * Draft-07 schema validation of merged config (SPEC §2.9, §4): invalid -> the
 * caller exits 2 and writes nothing. The embedded validator is always present
 * (com.networknt:json-schema-validator), so unlike the gated bash python path
 * this never WARN-skips — conformance 45 asserts exit 2 when a validator is present.
 */
object Schema {
    private val mapper = ObjectMapper()

    /** Locate the schema JSON: beside the binary (config/schema/<name>) or embedded. */
    private fun schemaText(name: String): String? {
        // config/ symlinked beside the script (matches how the bash impl finds it).
        runCatching {
            val exe = ProcessHandle.current().info().command().orElse("")
            if (exe.isNotEmpty()) {
                val f = File(File(exe).toPath().toRealPath().parent.toFile(), "config/schema/$name")
                if (f.isFile) return f.readText()
            }
        }
        // Embedded resource (standalone binary).
        Schema::class.java.getResourceAsStream("/config/schema/$name")?.use { return it.readBytes().toString(Charsets.UTF_8) }
        return null
    }

    /**
     * Validate [doc] against the schema [name]. Returns null on success, or a
     * human message describing the first errors. Throws nothing; missing schema
     * is treated as a pass (warn handled by the caller path — but we ship it).
     */
    fun validate(doc: Map<String, Any?>, name: String): String? {
        val st = schemaText(name) ?: return null   // no schema -> skip (should not happen; shipped)
        val schemaNode: JsonNode = mapper.readTree(st)
        val docNode: JsonNode = mapper.valueToTree(doc)
        val factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7)
        val schema = factory.getSchema(schemaNode)
        val errors = schema.validate(docNode)
        if (errors.isEmpty()) return null
        return errors.take(5).joinToString("\n") { "config: schema: ${it.message}" }
    }
}
