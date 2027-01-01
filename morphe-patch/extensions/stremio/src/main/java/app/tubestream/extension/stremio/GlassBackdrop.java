package app.tubestream.extension.stremio;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;

/**
 * A bar's background that blurs whatever is behind it, with the tinted glass drawn on top.
 * The source must not contain the host. Below Android 12 only the glass is drawn.
 */
final class GlassBackdrop extends Drawable {
    private final View host;
    private final View source;
    private final Drawable glass;
    private final float radiusPx;
    private final float blurPx;
    private final int backdropColor;
    private final Runnable beforeBlur;
    private final Path clip = new Path();
    private Object node;

    GlassBackdrop(View host, View source, Drawable glass, float radiusPx, float blurPx,
            int backdropColor, Runnable beforeBlur) {
        this.host = host;
        this.source = source;
        this.glass = glass;
        this.radiusPx = radiusPx;
        this.blurPx = blurPx;
        this.backdropColor = backdropColor;
        this.beforeBlur = beforeBlur;
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        if (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated()
                && source != null && source.isAttachedToWindow() && source.getWidth() > 0) {
            drawBlur(canvas, b);
        }
        glass.setBounds(b);
        glass.draw(canvas);
    }

    @android.annotation.TargetApi(31)
    private void drawBlur(Canvas canvas, Rect b) {
        beforeBlur.run();
        try {
            RenderNode blurred = (RenderNode) node;
            if (blurred == null) {
                blurred = new RenderNode("glass");
                blurred.setRenderEffect(RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP));
                node = blurred;
            }
            blurred.setPosition(0, 0, b.width(), b.height());
            int[] at = new int[2];
            int[] from = new int[2];
            host.getLocationInWindow(at);
            source.getLocationInWindow(from);
            Canvas recording = blurred.beginRecording();
            try {
                recording.drawColor(backdropColor);
                recording.translate(from[0] - at[0], from[1] - at[1]);
                source.draw(recording);
            } finally {
                blurred.endRecording();
            }
            float r = Math.min(radiusPx, Math.min(b.width(), b.height()) * 0.5f);
            clip.reset();
            clip.addRoundRect(b.left, b.top, b.right, b.bottom, r, r, Path.Direction.CW);
            int save = canvas.save();
            canvas.clipPath(clip);
            canvas.translate(b.left, b.top);
            canvas.drawRenderNode(blurred);
            canvas.restoreToCount(save);
        } catch (Throwable ignored) {
            // The tinted glass still draws without the blur
        }
    }

    @Override
    public void getOutline(Outline outline) {
        Rect b = getBounds();
        outline.setRoundRect(b, Math.min(radiusPx, Math.min(b.width(), b.height()) * 0.5f));
        outline.setAlpha(0.9f);
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter colorFilter) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
