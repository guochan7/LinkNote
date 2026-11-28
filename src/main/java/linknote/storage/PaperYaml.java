package linknote.storage;

import linknote.model.PaperData;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class PaperYaml {
    private PaperYaml() {
    }

    static PaperData read(Object rawPaper) throws IOException {
        var fields = mapping(rawPaper);
        Object rawYear = fields.get("year");
        if (rawYear != null && (!(rawYear instanceof Integer year) || year < 1 || year > 9999)) {
            throw new IOException("Paper 字段 year 须为 1 至 9999 之间的整数或留空。");
        }
        return new PaperData(strings(fields, "authors"), (Integer) rawYear, text(fields, "venue"),
                text(fields, "doi"), text(fields, "url"), text(fields, "research_question"), text(fields, "method"),
                strings(fields, "contributions"), strings(fields, "limitations"), text(fields, "evidence_scope"));
    }

    static Map<Object, Object> write(Object rawPaper, PaperData original, PaperData draft) throws IOException {
        var fields = new LinkedHashMap<Object, Object>(mapping(rawPaper));
        var previous = original == null ? Map.<String, Object>of() : knownFields(original);
        var updated = knownFields(draft);
        var unknown = new LinkedHashSet<>(strings(fields, "unknown_fields"));
        var changed = new LinkedHashSet<String>();
        updated.forEach((name, value) -> {
            if (value == null || (value instanceof List<?> list && list.isEmpty())) {
                unknown.add(name);
            } else if (!Objects.equals(previous.get(name), value)) {
                unknown.remove(name);
            }
            if (!Objects.equals(previous.get(name), value)) {
                changed.add(name);
            }
            fields.put(name, value);
        });
        fields.put("unknown_fields", List.copyOf(unknown));
        if (fields.get("sources") instanceof List<?> sources) {
            fields.put("sources", sources.stream().map(source -> {
                if (source instanceof Map<?, ?> entry && changed.contains(entry.get("field"))) {
                    var updatedSource = new LinkedHashMap<Object, Object>(entry);
                    updatedSource.put("verified", false);
                    return updatedSource;
                }
                return source;
            }).toList());
        } else if (!fields.containsKey("sources")) {
            fields.put("sources", new ArrayList<>());
        }
        return fields;
    }

    private static Map<String, Object> knownFields(PaperData paper) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("authors", new ArrayList<>(paper.authors()));
        fields.put("year", paper.year());
        fields.put("venue", paper.venue());
        fields.put("doi", paper.doi());
        fields.put("url", paper.url());
        fields.put("research_question", paper.researchQuestion());
        fields.put("method", paper.method());
        fields.put("contributions", new ArrayList<>(paper.contributions()));
        fields.put("limitations", new ArrayList<>(paper.limitations()));
        fields.put("evidence_scope", paper.evidenceScope());
        return fields;
    }

    private static Map<?, ?> mapping(Object value) throws IOException {
        if (value == null) {
            return Map.of();
        }
        if (value instanceof Map<?, ?> fields) {
            return fields;
        }
        throw new IOException("Paper 的 paper 字段须为 YAML 映射。");
    }

    private static String text(Map<?, ?> fields, String name) throws IOException {
        Object value = fields.get(name);
        if (value == null || value instanceof String) {
            return (String) value;
        }
        throw new IOException("Paper 字段 " + name + " 须为文本或留空。");
    }

    private static List<String> strings(Map<?, ?> fields, String name) throws IOException {
        Object value = fields.get(name);
        if (value == null) {
            return List.of();
        }
        if (value instanceof List<?> list && list.stream().allMatch(String.class::isInstance)) {
            return list.stream().map(String.class::cast).toList();
        }
        throw new IOException("Paper 字段 " + name + " 须为文本列表。");
    }
}
