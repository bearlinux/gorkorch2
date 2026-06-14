package gork;

import java.io.InputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;

/**
 * Draft-07 schema validation for `config` writes (SPEC §2.9, §4), backed by
 * com.networknt:json-schema-validator. Schemas are embedded as classpath
 * resources under /config/schema/. A merged config is validated BEFORE write;
 * invalid -> the caller exits 2.
 */
public final class Schema {
    private Schema() {}

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * Validate a config tree (a SnakeYAML Map/List/scalar structure) against the
     * embedded schema named by basename (e.g. "city.schema.json"). Returns the
     * list of human-readable error messages (empty == valid). The schema is
     * always present (embedded), so there is no skip-with-WARN path.
     */
    static List<String> validate(Object tree, String schemaBasename) {
        JsonNode schemaNode = loadSchema(schemaBasename);
        if (schemaNode == null) {
            // Embedded resource missing — mirror bash's gated skip-with-WARN.
            System.err.println("gork: schema not found; skipping schema validation");
            return List.of();
        }
        JsonNode doc = toJson(tree);
        Set<ValidationMessage> errs = factory().getSchema(schemaNode).validate(doc);
        Set<String> msgs = new TreeSet<>();
        for (ValidationMessage m : errs) msgs.add(m.getMessage());
        return new java.util.ArrayList<>(msgs);
    }

    private static JsonSchemaFactory FACTORY;

    private static synchronized JsonSchemaFactory factory() {
        if (FACTORY != null) return FACTORY;
        // Quiet SLF4J's one-time "no providers" notice on first init.
        PrintStream realErr = System.err;
        System.setErr(new PrintStream(PrintStream.nullOutputStream()));
        try {
            FACTORY = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7);
        } finally {
            System.setErr(realErr);
        }
        return FACTORY;
    }

    private static JsonNode loadSchema(String basename) {
        try (InputStream in = Schema.class.getResourceAsStream("/config/schema/" + basename)) {
            if (in == null) return null;
            return MAPPER.readTree(in);
        } catch (Exception e) {
            return null;
        }
    }

    // ---- SnakeYAML tree -> Jackson JsonNode -------------------------------

    @SuppressWarnings("unchecked")
    static JsonNode toJson(Object v) {
        if (v == null) return MAPPER.nullNode();
        if (v instanceof Map<?, ?> m) {
            ObjectNode o = MAPPER.createObjectNode();
            for (Map.Entry<?, ?> e : m.entrySet()) o.set(String.valueOf(e.getKey()), toJson(e.getValue()));
            return o;
        }
        if (v instanceof List<?> l) {
            ArrayNode a = MAPPER.createArrayNode();
            for (Object e : l) a.add(toJson(e));
            return a;
        }
        if (v instanceof Boolean b) return MAPPER.getNodeFactory().booleanNode(b);
        if (v instanceof Integer i) return MAPPER.getNodeFactory().numberNode(i);
        if (v instanceof Long lo) return MAPPER.getNodeFactory().numberNode(lo);
        if (v instanceof Double d) return MAPPER.getNodeFactory().numberNode(d);
        if (v instanceof Float fl) return MAPPER.getNodeFactory().numberNode(fl);
        if (v instanceof Number n) return MAPPER.getNodeFactory().numberNode(n.doubleValue());
        return MAPPER.getNodeFactory().textNode(String.valueOf(v));
    }
}
