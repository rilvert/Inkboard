package de.inkboard;

import android.graphics.Color;
import android.graphics.Typeface;

import java.util.Objects;

final class BoardTextStyle {
    enum Alignment { LEFT, CENTER, RIGHT }
    enum Font { DEFAULT, SERIF, MONOSPACE }

    static final int BOLD = Typeface.BOLD;
    static final int ITALIC = Typeface.ITALIC;
    static final int UNDERLINE = 4;
    static final int STRIKETHROUGH = 8;
    static final int AUTO_SIZE = 16;
    static final int MIN_SIZE = 10;
    static final int MAX_SIZE = 48;

    final int size, flags, color;
    final Alignment alignment;
    final Font font;

    BoardTextStyle(int size, int flags) {
        this(size, flags, Color.BLACK, Alignment.LEFT, Font.DEFAULT);
    }

    BoardTextStyle(int size, int flags, int color, Alignment alignment, Font font) {
        this.size = Math.max(MIN_SIZE, Math.min(MAX_SIZE, size));
        this.flags = flags & (BOLD | ITALIC | UNDERLINE | STRIKETHROUGH | AUTO_SIZE);
        this.color = color;
        this.alignment = alignment;
        this.font = font;
    }

    boolean has(int flag) {
        return (flags & flag) != 0;
    }

    BoardTextStyle withSize(int value) {
        return new BoardTextStyle(value, flags, color, alignment, font);
    }

    Typeface typeface() {
        Typeface family;
        switch (font) {
            case SERIF: family = Typeface.SERIF; break;
            case MONOSPACE: family = Typeface.MONOSPACE; break;
            default: family = Typeface.DEFAULT;
        }
        return Typeface.create(family, flags & (BOLD | ITALIC));
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof BoardTextStyle)) return false;
        BoardTextStyle style = (BoardTextStyle) other;
        return size == style.size && flags == style.flags && color == style.color
                && alignment == style.alignment && font == style.font;
    }

    @Override public int hashCode() {
        return Objects.hash(size, flags, color, alignment, font);
    }
}
