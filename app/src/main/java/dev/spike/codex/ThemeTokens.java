package dev.spike.codex;

import java.util.*;
import java.util.regex.*;

/** Immutable, framework-free palette. Only opaque sRGB colors are accepted from files. */
public final class ThemeTokens {
    private static final int[] NIGHT = {
        0xff1b1917, 0xff24211e, 0xff2d2925, 0x22f5e3ce,
        0xfff2ede6, 0xff9e958a, 0xff82b1f2, 0xff222b3a,
        0xffff9383, 0xffffba70, 0xff92c9bc, 0xff22302d
    };
    private static final int[] DAY = {
        0xfff7f5f0, 0xffffffff, 0xffefece5, 0x1c5d4129,
        0xff1f1c18, 0xff766e64, 0xff28508c, 0xffedf2f9,
        0xffa73532, 0xff7e4c1d, 0xff35675f, 0xffe9f1ed
    };
    // Raw swatches are used for artwork and indicators. Small type and filled
    // controls need a stronger ink on the darkest/lightest secondary surfaces.
    public final int accentInk, mutedInk;
    public final int radiusSheet = 26;
    private static final List<String> NAMES =
            Arrays.asList(
                    "background",
                    "surface",
                    "field",
                    "outline",
                    "text",
                    "muted",
                    "accent",
                    "accentSurface",
                    "danger",
                    "warning",
                    "link",
                    "linkSurface");
    public final int BG, CARD, FIELD, LINE, TEXT, MUTED, ACCENT, ACCENTBG, RED, AMBER, BLUE, BLUEBG;
    public final int scrim, highlight, ripple, systemBar, artboard;
    public final int hairline = 1,
            iconInset = 11,
            radiusSmall,
            radiusCard,
            radiusLarge,
            inline,
            tiny,
            small,
            gap,
            inset,
            gutter,
            section,
            edge;
    public final boolean dark, darkBarIcons;

    private ThemeTokens(boolean night, int[] c, int radius, int space, boolean builtin) {
        dark = night;
        darkBarIcons = !night;
        BG = c[0];
        CARD = c[1];
        FIELD = c[2];
        LINE = c[3];
        TEXT = c[4];
        MUTED = c[5];
        ACCENT = c[6];
        ACCENTBG = c[7];
        RED = c[8];
        AMBER = c[9];
        BLUE = c[10];
        BLUEBG = c[11];
        accentInk = builtin || ACCENT == (night ? NIGHT : DAY)[6] ? readable(ACCENT) : ACCENT;
        mutedInk = MUTED == (night ? NIGHT : DAY)[5] ? readable(MUTED) : MUTED;
        scrim = night ? 0x990e0c0b : 0x57251d17;
        highlight = 0x38000000 | (ACCENT & 0xffffff);
        ripple = 0x22000000 | (ACCENT & 0xffffff);
        systemBar = 0x00000000;
        artboard = 0xffffffff;
        radiusSmall = Math.max(4, radius - 6);
        radiusCard = radius;
        radiusLarge = radius + 6;
        inline = space / 4;
        tiny = space / 2;
        small = space - 2;
        gap = space;
        inset = space + space / 2;
        gutter = space * 2;
        section = gutter + space / 2;
        edge = space * 3;
        if (minContrast() < 5.0 || contrast(night ? 0xffffffff : 0xff000000, BG) < 5.0)
            throw new IllegalArgumentException();
        for (int surface : new int[] {BG, CARD, FIELD, ACCENTBG, BLUEBG}) {
            if (contrast(night ? 0xffffffff : 0xff000000, surface) < 5.0)
                throw new IllegalArgumentException();
        }
    }

    public static final ThemeTokens DARK = new ThemeTokens(true, NIGHT, 16, 8, true);
    public static final ThemeTokens LIGHT = new ThemeTokens(false, DAY, 16, 8, true);

    public enum Palette {
        INK("ink", "藏青墨", LIGHT, DARK),
        PINE("pine", "松烟青黛", pair(false, 0xff1e665e, 0xffeaf4f2), pair(true, 0xff6ec8bc, 0xff1f302e)),
        IRIS("iris", "暮色紫藤", pair(false, 0xff5f468f, 0xfff1eef8), pair(true, 0xffb8a2e8, 0xff2a2438)),
        CLAY("clay", "朱砂红陶", pair(false, 0xffb53d24, 0xfffbefeb), pair(true, 0xfff0937b, 0xff362420));

        static final String PREF = "accent_palette";
        public final String id, label;
        private final ThemeTokens day, night;

        Palette(String id, String label, ThemeTokens day, ThemeTokens night) {
            this.id = id;
            this.label = label;
            this.day = day;
            this.night = night;
        }

        static Palette from(String id) {
            for (Palette p : values()) if (p.id.equals(id)) return p;
            return INK;
        }

        public ThemeTokens tokens(boolean dark) { return dark ? night : day; }
    }

    private static ThemeTokens pair(boolean dark, int accent, int surface) {
        int[] colors = (dark ? NIGHT : DAY).clone();
        colors[6] = accent;
        colors[7] = surface;
        return new ThemeTokens(dark, colors, 16, 8, true);
    }

    private static double channel(int c) {
        double x = (c & 255) / 255d;
        return x <= 0.04045 ? x / 12.92 : Math.pow((x + 0.055) / 1.055, 2.4);
    }

    private static double lum(int c) {
        return .2126 * channel(c >> 16) + .7152 * channel(c >> 8) + .0722 * channel(c);
    }

    public static double contrast(int a, int b) {
        double x = lum(a) + .05, y = lum(b) + .05;
        return Math.max(x, y) / Math.min(x, y);
    }

    private int readable(int color) {
        for (int i = 0; i <= 32; i++) {
            int ink = 0xff000000;
            for (int shift = 0; shift < 24; shift += 8) {
                int a = (color >> shift) & 255, b = (TEXT >> shift) & 255;
                ink |= ((a * (32-i) + b * i) / 32) << shift;
            }
            if (onSurfaces(ink) >= 5.0) return ink;
        }
        return TEXT;
    }

    public int ink(int color) {
        return color == ACCENT ? accentInk : color == MUTED ? mutedInk : color;
    }

    private double onSurfaces(int ink) {
        double min = 21;
        for (int bg : new int[] {BG, CARD, FIELD, ACCENTBG, BLUEBG})
            min = Math.min(min, contrast(ink, bg));
        return min;
    }

    public double minContrast() {
        double min = 21;
        for (int text : new int[] {TEXT, mutedInk, accentInk, RED, AMBER, BLUE})
            min = Math.min(min, onSurfaces(text));
        return min;
    }

    static String css(int value) {
        return String.format(Locale.ROOT, "#%06x", value & 0xffffff);
    }

    // Flat, bounded JSON subset. Reject duplicate keys, comments, floats, nested structures and
    // trailing data.
    private static final Pattern PAIR =
            Pattern.compile(
                    "\\s*\"([A-Za-z]+)\"\\s*:\\s*(\"(?:#[a-fA-F0-9]{6}|light|dark)\"|0|[1-9][0-9]?)\\s*([,}])");

    public static ThemeTokens parse(String json, boolean systemDark) {
        if (json == null || json.length() > 8192) throw new IllegalArgumentException();
        String s = json.trim();
        if (!s.startsWith("{")) throw new IllegalArgumentException();
        Map<String, String> props = new HashMap<>();
        Matcher m = PAIR.matcher(s);
        int index = 1;
        while (true) {
            if (!m.region(index, s.length()).lookingAt()
                    || props.put(m.group(1), m.group(2)) != null)
                throw new IllegalArgumentException();
            index = m.end();
            if (m.group(3).equals("}")) break;
        }
        if (index != s.length()) throw new IllegalArgumentException();
        String base = props.remove("base");
        if (base != null && !base.equals("\"dark\"") && !base.equals("\"light\""))
            throw new IllegalArgumentException();
        boolean night = base == null ? systemDark : base.equals("\"dark\"");
        int[] colors = (night ? NIGHT : DAY).clone();
        int radius = Integer.parseInt(props.getOrDefault("radius", "16")),
                space = Integer.parseInt(props.getOrDefault("spacing", "8"));
        props.remove("radius");
        props.remove("spacing");
        if (radius < 8 || radius > 28 || space < 6 || space > 10)
            throw new IllegalArgumentException();
        for (Map.Entry<String, String> e : props.entrySet()) {
            int i = NAMES.indexOf(e.getKey());
            String v = e.getValue();
            if (i < 0 || !v.startsWith("\"#")) throw new IllegalArgumentException();
            colors[i] = 0xff000000 | Integer.parseInt(v.substring(2, 8), 16);
        }
        return new ThemeTokens(night, colors, radius, space, false);
    }

    private static volatile ThemeProvider extension;

    public static void install(ThemeProvider provider) {
        extension = provider;
    }

    public static ThemeTokens resolve(boolean systemDark, String mode, String json) {
        return resolve(systemDark, mode, json, null);
    }

    public static ThemeTokens resolve(boolean systemDark, String mode, String json, String paletteId) {
        Palette palette = Palette.from(paletteId);
        try {
            ThemeProvider source = extension;
            if (source != null) {
                ThemeTokens custom = source.provide(systemDark, mode, json);
                if (custom != null) return custom;
            }
            if ("custom".equals(mode)) return parse(json, systemDark);
            if ("dark".equals(mode)) return palette.night;
            if ("light".equals(mode)) return palette.day;
        } catch (RuntimeException ignored) {
        }
        return palette.tokens(systemDark);
    }
}
