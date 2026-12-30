package dev.spike.codex;

/** A single selection per conversation. Recycled views and repeated text have no identity. */
final class MessageSelection {
    private String selected;
    boolean is(String rowId) { return rowId != null && rowId.equals(selected); }
    void clear() { selected = null; }
    void toggle(String rowId) { selected = is(rowId) ? null : rowId; }

    static boolean tap(boolean protectedTarget, boolean moved, boolean selecting,
                       long elapsed, int longPress) {
        return !protectedTarget && !moved && !selecting && elapsed >= 0 && elapsed < longPress;
    }
}
