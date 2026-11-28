package linknote.model;

/** A rendered image URL and the source range to replace in a shared copy. */
public record MarkdownImageReference(String destination, int start, int end, String prefix, String suffix) {
    public String withDestination(String portablePath) {
        return prefix + portablePath + suffix;
    }
}
