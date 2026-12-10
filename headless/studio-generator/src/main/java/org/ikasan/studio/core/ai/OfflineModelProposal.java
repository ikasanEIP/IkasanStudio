package org.ikasan.studio.core.ai;

import com.fasterxml.jackson.core.JsonParser.Feature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.persistence.json.StudioJson;

/** File exchange contract: no transport or IDE dependency, and no model writes. */
public final class OfflineModelProposal {
    private OfflineModelProposal() { }

    public static ModelProposal.Prepared prepare(String proposalJson, byte[] savedModel,
                                                 Map<String, Object> liveModel) throws Exception {
        if (proposalJson.length() > 1_048_576) throw new IllegalArgumentException("Proposal exceeds 1 MiB.");
        ObjectMapper json = StudioJson.newObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(Feature.STRICT_DUPLICATE_DETECTION);
        JsonNode proposal = json.readTree(proposalJson);
        if (proposal == null || !proposal.isObject()) throw new IllegalArgumentException("Expected a Studio proposal JSON object.");
        Set<String> allowed = Set.of("formatVersion", "baseModelSha256", "operations");
        proposal.fieldNames().forEachRemaining(key -> {
            if (!allowed.contains(key)) throw new IllegalArgumentException("Unknown proposal field: " + key);
        });
        if (!proposal.path("formatVersion").isIntegralNumber() || proposal.path("formatVersion").intValue() != 1)
            throw new IllegalArgumentException("Expected proposal formatVersion 1.");
        String digest = proposal.path("baseModelSha256").asText();
        if (!digest.matches("[a-fA-F0-9]{64}") || !digest.equalsIgnoreCase(sha256(savedModel)))
            throw new IllegalArgumentException("The saved model has changed. Ask the AI to read it again and create a fresh proposal.");
        Module persisted = ComponentIO.validatePersistedModuleJson(new String(savedModel, StandardCharsets.UTF_8), "Proposal base model", false);
        // Compare JSON values: persisted parsing may use a different Java numeric wrapper
        // (for example Integer versus Long) for an otherwise identical property.
        JsonNode savedSnapshot = json.readTree(json.writeValueAsString(LiveModelSnapshot.capture(persisted)));
        JsonNode currentSnapshot = json.readTree(json.writeValueAsString(liveModel));
        if (!savedSnapshot.equals(currentSnapshot)) {
            String difference = firstDifference(savedSnapshot, currentSnapshot, "");
            throw new IllegalArgumentException("Studio has changes that are not in the saved model. First differing model field: "
                    + difference + " (values omitted). Apply or cancel pending property edits through Studio and save the model, then ask the AI for a fresh proposal. "
                    + "Refreshing the saved-file hash alone will not resolve this mismatch.");
        }
        return ModelProposal.prepare(liveModel, proposal.path("operations"));
    }

    /** Report a deterministic field path, never the potentially sensitive property values. */
    private static String firstDifference(JsonNode saved, JsonNode live, String path) {
        if (saved != null && live != null && saved.isObject() && live.isObject()) {
            Set<String> keys = new TreeSet<>();
            saved.fieldNames().forEachRemaining(keys::add);
            live.fieldNames().forEachRemaining(keys::add);
            for (String key : keys) {
                JsonNode before = saved.get(key);
                JsonNode after = live.get(key);
                if (!java.util.Objects.equals(before, after)) {
                    String segment = key.replace("~", "~0").replace("/", "~1").replaceAll("[\\p{Cntrl}]", "?");
                    return firstDifference(before, after, path + "/" + segment);
                }
            }
        } else if (saved != null && live != null && saved.isArray() && live.isArray()) {
            int common = Math.min(saved.size(), live.size());
            for (int index = 0; index < common; index++) {
                if (!saved.get(index).equals(live.get(index)))
                    return firstDifference(saved.get(index), live.get(index), path + "/" + index);
            }
            if (saved.size() != live.size()) return boundedPath(path + "/" + common);
        }
        return boundedPath(path);
    }

    private static String boundedPath(String path) {
        if (path.isEmpty()) return "/";
        return path.length() <= 240 ? path : path.substring(0, 240) + "…";
    }

    public static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
