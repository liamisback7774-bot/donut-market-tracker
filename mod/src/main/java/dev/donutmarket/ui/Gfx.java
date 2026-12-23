package dev.donutmarket.ui;

/** The few drawing calls the dashboard needs, so its layout has no Minecraft dependency. */
public interface Gfx {
    /** Fills from (x1,y1) inclusive to (x2,y2) exclusive with an ARGB colour. */
    void fill(int x1, int y1, int x2, int y2, int color);

    void text(String s, int x, int y, int color);

    int width(String s);

    /** 16x16 item icon. */
    void item(String itemId, int x, int y);

    void clip(int x1, int y1, int x2, int y2);

    void unclip();
}
