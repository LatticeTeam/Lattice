package cn.kycraft.lattice.content.line;

import java.util.Map;
import java.util.Objects;

/** Display text and host-defined fields. Duplicate labels are valid and never determine connectivity. */
public record Label(String text, Map<String, String> fields) {
    /** A blank label shared by unmarked parts. */
    public static final Label EMPTY = new Label("");

    /** Takes a snapshot, also suitable for permanently printed markers. */
    public Label {
        Objects.requireNonNull(text);
        fields = Map.copyOf(fields);
    }

    /** Creates a plain text label. */
    public Label(String text) {
        this(text, Map.of());
    }
}
