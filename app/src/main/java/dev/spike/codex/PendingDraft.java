package dev.spike.codex;

import java.util.*;

/** Staged files live in NativeKit.temp, shared by account roots. Transfer ownership
 * instead of recording the same disposable file in two editable conversations. */
final class PendingDraft {
    final String text;
    final List<String> images;
    PendingDraft(String text, List<String> staged) {
        this.text = text;
        images = new ArrayList<>(staged);
    }
    boolean empty() { return text.isEmpty() && images.isEmpty(); }
    String restore(List<String> staged) {
        staged.clear();
        staged.addAll(images);
        return text;
    }
}
