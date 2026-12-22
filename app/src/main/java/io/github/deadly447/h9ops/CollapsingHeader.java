package io.github.deadly447.h9ops;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.LinearLayout;
import android.widget.ListView;

/**
 * The radio card and the rows under it, drawn over the top of the list. As the list scrolls,
 * the card closes from the bottom up in step with it (all but its top line), and the rows
 * under the card move up with it, so nothing jumps and nothing animates on a timer. Back at
 * the top of the list the card is open again. Let go with the card part-way and it glides to
 * open or closed, whichever is nearer.
 *
 * The list sits under the header with its top padding set to the header's full height, and
 * scrolls under it (clipToPadding off); the header has a solid background, so rows never
 * show through it.
 */
final class CollapsingHeader {
    private final LinearLayout column;
    private final RadioCard card;
    private final ListView list;
    private final View[] under;          // the rows below the card, in the column
    private final View[] padded;         // views that sit below the header (empty text, map)
    private final Rect clip = new Rect();
    private int cut, headerH = -1;
    private boolean touching;

    /**
     * @param column the header: the card, then the rows in {@code under}
     * @param padded views laid out in the same frame as the list that must start below the
     *               header (their top margin follows its height)
     */
    CollapsingHeader(LinearLayout column, RadioCard card, ListView list, View[] under, View[] padded) {
        this.column = column;
        this.card = card;
        this.list = list;
        this.under = under;
        this.padded = padded;
        column.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot || r - l != or - ol) column.post(this::fitToHeader);
        });
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView v, int state) {
                touching = state == SCROLL_STATE_TOUCH_SCROLL;
                if (state != SCROLL_STATE_IDLE) {
                    // a swipe, not a tap: no row stays highlighted while the list moves
                    v.setPressed(false);
                    for (int i = 0; i < v.getChildCount(); i++) v.getChildAt(i).setPressed(false);
                } else {
                    settle();
                }
            }

            @Override
            public void onScroll(AbsListView v, int first, int visible, int total) {
                update();
            }
        });
    }

    /** The header's height changed (another tab, the card filled in, …): the list and the views
     *  below start under it again. */
    void fitToHeader() {
        int h = column.getHeight();
        if (h != headerH) {
            headerH = h;
            list.setPadding(list.getPaddingLeft(), h, list.getPaddingRight(), list.getPaddingBottom());
            for (View v : padded) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
                if (lp.topMargin != h) {
                    lp.topMargin = h;
                    v.setLayoutParams(lp);
                }
            }
        }
        update();
    }

    /** px the list has scrolled from its top (a large number once the first row is gone). */
    private int scrolled() {
        if (list.getVisibility() != View.VISIBLE || list.getChildCount() == 0) return 0;
        if (list.getFirstVisiblePosition() > 0) return Integer.MAX_VALUE / 4;
        return Math.max(0, list.getPaddingTop() - list.getChildAt(0).getTop());
    }

    private int max() {
        return list.getVisibility() == View.VISIBLE ? card.collapsible() : 0;
    }

    /** Follows the list: the card closes as far as the list has scrolled. */
    void update() {
        apply(Math.min(max(), scrolled()));
    }

    private void apply(int c) {
        cut = c;
        card.setCut(c);
        for (View v : under) v.setTranslationY(-c);
        clip.set(0, 0, column.getWidth(), Math.max(0, column.getHeight() - c));
        column.setClipBounds(c == 0 ? null : clip);
    }

    /** Let go with the card part-way: glide to open or closed, whichever is nearer. */
    private void settle() {
        int max = max();
        if (touching || cut <= 0 || cut >= max || list.getFirstVisiblePosition() > 0) return;
        list.smoothScrollBy(cut < max / 2 ? -cut : max - cut, 180);
    }

    /** The card is (part) closed. */
    boolean collapsed() { return cut > 0; }

    /** Back to the top of the list, which opens the card. */
    void scrollToTop() {
        if (list.getFirstVisiblePosition() == 0) list.smoothScrollBy(-scrolled(), 250);
        else list.smoothScrollToPositionFromTop(0, 0, 300);
    }
}
