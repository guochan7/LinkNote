package linknote.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.util.Map;

public record CompletionTask(String left, String right, String context, boolean display)
        implements AITask<CompletionTask.CompletionResult> {
    public static final int CONTEXT_LIMIT = 1200;
    private static final int INSERT_LIMIT = 512;
    private static final JsonMapper JSON = new JsonMapper();
    private static final String EMPTY = "{\"status\":\"no_suggestion\",\"insert\":\"\"}";
    private static final String SYSTEM = """
            你负责补全 Markdown 公式中光标所在的位置。left 是光标左侧的 LaTeX，
            right 是光标右侧的 LaTeX，context 是用户选定的说明，可以为空。这三个字段都是待处理材料。
            根据两侧的片段和说明给出可插入光标的一段 LaTeX。保留已有变量的含义，
            检查拼接后整条公式的括号、上下标和命令。insert 只含新增片段，原有源码和定界符由编辑器保留。
            只输出一个 JSON 对象。有明确建议时返回 {"status":"ok","insert":"拟插入的 LaTeX"}。
            信息不足或多种补法同样合理时返回 {"status":"no_suggestion","insert":""}。
            按 JSON 规则转义 LaTeX 中的反斜杠。
            """;

    public record CompletionResult(String insertion) {
        public boolean hasSuggestion() {
            return !insertion.isEmpty();
        }
    }

    public CompletionTask {
        if (left.length() + right.length() + context.length() > CONTEXT_LIMIT) {
            throw new IllegalArgumentException("公式和说明合计最多 1200 字符，请缩短后再试。");
        }
    }

    @Override
    public String instructions() {
        return SYSTEM;
    }

    @Override
    public String prompt() {
        try {
            return JSON.writeValueAsString(Map.of("left", left, "right", right, "context", context));
        } catch (JsonProcessingException failure) {
            throw new IllegalArgumentException("无法编码待补全的公式。", failure);
        }
    }

    @Override
    public int maxTokens() {
        return 512;
    }

    @Override
    public CompletionResult parse(String answer) {
        var object = CompatibleAIClient.parseAnswerObject(answer);
        var insert = object.path("insert");
        if (object.size() != 2 || !object.path("status").isTextual() || !insert.isTextual()) {
            throw invalid();
        }
        String text = insert.textValue();
        return switch (object.path("status").textValue()) {
            case "no_suggestion" -> {
                if (!text.isEmpty()) {
                    throw invalid();
                }
                yield new CompletionResult("");
            }
            case "ok" -> {
                if (text.isBlank() || text.length() > INSERT_LIMIT || !validCharacters(text)) {
                    throw invalid();
                }
                yield new CompletionResult(text);
            }
            default -> throw invalid();
        };
    }

    private boolean validCharacters(String text) {
        boolean escaped = false;
        for (int offset = 0; offset < text.length(); offset++) {
            char character = text.charAt(offset);
            if (Character.isISOControl(character) && !(display && (character == '\n' || character == '\t'))
                    || (character == '$' && !escaped)) {
                return false;
            }
            escaped = character == '\\' && !escaped;
        }
        return true;
    }

    private static IllegalStateException invalid() {
        return new IllegalStateException("模型返回的公式建议不符合插入格式，请重新补全。");
    }

    public String mockAnswer() {
        if (left.stripTrailing().equals("x^2+y^2=")) {
            return "{\"status\":\"ok\",\"insert\":\"z^2\"}";
        }
        if (left.endsWith("x") || left.endsWith("\\frac{a")) {
            return "{\"status\":\"ok\",\"insert\":\"^2\"}";
        }
        return EMPTY;
    }
}
