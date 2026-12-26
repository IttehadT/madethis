/*
 * This small boundary is shared by browser requests, database reads and MCP.
 * Parse the request once as a tree to distinguish JSON numbers from strings.
 * A private Jackson mapper rejects duplicate keys and unexpected properties.
 * Then Jackson constructs the typed records, running all field checks.
 * Count bytes after applying defaults, since one character can use several bytes.
 * PostgreSQL also checks the length of its normalized JSONB representation.
 * Convert parsing errors to a fixed message. A CV must never reach a log.
 */
package org.madethis.platform.cv;

import tools.jackson.core.JacksonException; // One parent for parse and binding failures.
import tools.jackson.core.StreamReadFeature; // Check duplicate field names while reading.
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class CvCodec {
    static final int LIMIT = 250 * 1024; // KiB uses 1,024 bytes per unit.
    private static final JsonMapper JSON = JsonMapper.builder()
            // Absent checkboxes default to false on a partial document. check() still rejects explicit null.
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    /** The owner is deliberately absent. The authenticated session or grant supplies it. */
    record Change(long expectedRevision, CvDocument document) {}

    static Change parse(byte[] input) {
        CvDocument.require(input.length <= LIMIT + 1024); // Reserve one KiB for the revision envelope.
        try {
            JsonNode root = JSON.readTree(input);
            CvDocument.require(root != null && root.isObject() && root.has("expectedRevision") && root.has("document"));
            check(root,"",0);
            Change change = JSON.treeToValue(root, Change.class);
            CvDocument.require(change.document() != null && change.expectedRevision() >= 0
                    && change.expectedRevision() < 9007199254740991L); // Stay within a JavaScript safe integer.
            CvDocument.require(JSON.writeValueAsBytes(change.document()).length <= LIMIT);
            return change;
        } catch (JacksonException | IllegalArgumentException rejected) {
            throw new IllegalArgumentException("Invalid CV"); // Exclude Jackson's input excerpt and cause.
        }
    }

    // Jackson can normally convert numbers into strings. Require each scalar's actual wire type.
    private static void check(JsonNode value, String field, int depth) {
        CvDocument.require(depth <= 8);
        if (value.isObject()) {
            for (var item : value.properties()) check(item.getValue(), item.getKey(), depth + 1);
        } else if (value.isArray()) {
            CvDocument.require(value.size() <= 25);
            for (JsonNode item : value) check(item,field,depth + 1);
        } else {
            CvDocument.require(switch (field) {
                case "expectedRevision", "schemaVersion" -> value.isIntegralNumber();
                case "indexable", "current" -> value.isBoolean();
                case "photoId" -> value.isNull() || value.isString() && value.asString().matches(
                        "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
                default -> value.isString();
            });
        }
    }

    static String encode(CvDocument document) { return JSON.writeValueAsString(document); }
    static CvDocument decode(String stored) { return JSON.readValue(stored, CvDocument.class); }
}
