package dev.spike.codex;

/** A single priority order for predictive back and legacy keys. */
enum UxBack {
    COMPOSER, LOG, CANDIDATES, DRAWER, HISTORY, SYSTEM;

    static UxBack target(boolean composing,boolean reading,boolean suggesting,boolean drawer,boolean history) {
        if(composing)return COMPOSER;
        if(reading)return LOG;
        if(suggesting)return CANDIDATES;
        if(drawer)return DRAWER;
        return history?HISTORY:SYSTEM;
    }
}
