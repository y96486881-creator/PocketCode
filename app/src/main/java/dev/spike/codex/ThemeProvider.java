package dev.spike.codex;

/**
 * Register a source extension before MainActivity.onCreate, for example in Application.onCreate.
 */
public interface ThemeProvider {
    ThemeTokens provide(boolean systemDark, String mode, String skinJson);
}
