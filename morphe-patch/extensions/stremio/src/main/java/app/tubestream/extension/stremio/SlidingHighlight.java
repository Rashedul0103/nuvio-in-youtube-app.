package app.tubestream.extension.stremio;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.animation.PathInterpolator;

/** The active tab's background, able to glide in from where the last one was. */
final class SlidingHighlight extends Drawable {
    private final Drawable inner;
    private float left;
    private float extraWidth;

    SlidingHighlight(Drawable inner) {
        this.inner = inner;
    }

    void slideFrom(float offset, float widthDifference) {
        left = offset;
        extraWidth = widthDifference;
        ValueAnimator animator = ValueAnimator.ofFloat(1f, 0f);
        animator.setDuration(320L);
        animator.setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f));
        animator.addUpdateListener(a -> {
            float remaining = (float) a.getAnimatedValue();
            left = offset * remaining;
            extraWidth = widthDifference * remaining;
            invalidateSelf();
        });
        animator.start();
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        int x = b.left + Math.round(left);
        inner.setBounds(x, b.top, x + b.width() + Math.round(extraWidth), b.bottom);
        inner.draw(canvas);
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter colorFilter) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
