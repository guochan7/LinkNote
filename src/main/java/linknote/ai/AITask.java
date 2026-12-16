package linknote.ai;

public interface AITask<R> {
    int MATERIAL_LIMIT = 32_000;
    int MAX_INPUT = 128_000;

    String prompt();

    default String instructions() {
        return "";
    }

    int maxTokens();

    R parse(String answer);

    static void checkMaterial(String material) {
        if (material.isBlank()) {
            throw new IllegalArgumentException("请先提供待处理的文本。");
        }
        if (material.codePointCount(0, material.length()) > MAX_INPUT) {
            throw new IllegalArgumentException("材料超过 128000 字符，请缩小选区或减少粘贴的内容。");
        }
    }
}
