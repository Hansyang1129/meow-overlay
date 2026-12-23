package com.meow.overlay.client;

/** Shared rects so Chat / Forum / Review views stay aligned with the same layout. */
record OverlayLayout(
        int sx, int sy, int sw, int sh,   // sidebar
        int mx, int my, int mw, int mh,   // main content
        int ix, int iy, int iw, int ih,   // input field
        int bx, int by, int bw, int bh,   // send button
        int tabH                          // top view-switcher height inside sidebar
) {}
