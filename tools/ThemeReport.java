import dev.spike.codex.ThemeTokens;
import java.nio.file.*;
import java.util.Locale;

public final class ThemeReport {
    static void gate(String name,ThemeTokens theme) {
        double contrast=theme.minContrast();
        if(contrast<5.0)throw new AssertionError(name);
        System.out.printf(Locale.ROOT,"%s %.6f%n",name,contrast);
    }
    public static void main(String[] files)throws Exception {
        for (ThemeTokens.Palette palette : ThemeTokens.Palette.values()) {
            gate(palette.label+" light",palette.tokens(false));
            gate(palette.label+" dark",palette.tokens(true));
        }
        for(String path:files)gate(path,ThemeTokens.parse(Files.readString(Path.of(path)),false));
    }
}
