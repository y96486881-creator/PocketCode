package dev.spike.codex;

final class DeliveryGroup {
    boolean expanded;
    int count = -1;
    void toggle() { expanded = !expanded; }
    String heading() {
        return "交付产物箱 · " + (count<0 ? "…" : count) + (expanded ? "  ▾" : "  ▸");
    }
}
