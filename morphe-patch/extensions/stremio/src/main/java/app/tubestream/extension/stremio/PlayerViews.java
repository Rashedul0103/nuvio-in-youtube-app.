package app.tubestream.extension.stremio;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.media3.common.text.Cue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Canvas-drawn player overlays. No media3-ui, XML or R lookups, like the rest of the player. */
final class PlayerViews {
    private PlayerViews() {}

    private static Paint textPaint(View v, float sp) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(sp * v.getResources().getDisplayMetrics().scaledDensity);
        return p;
    }

    /** Seek timeline: thickens while dragged, shows a time bubble and marks skippable segments. */
    static final class TimeBar extends View {
        static final int MAX = 10_000;

        interface Listener {
            void onScrubStart();
            void onScrubMove(int progress);
            void onScrubStop(int progress);
        }

        interface Formatter {
            String label(int progress);
        }

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bubbleText;
        private final float density;
        private final Listener listener;
        private final Formatter formatter;
        private List<float[]> segments = Collections.emptyList();
        private int accent = Color.WHITE;
        private int progress;
        private int buffered;
        private boolean dragging;
        private float grow;
        private ValueAnimator animator;

        TimeBar(Context context, Listener listener, Formatter formatter) {
            super(context);
            this.listener = listener;
            this.formatter = formatter;
            density = getResources().getDisplayMetrics().density;
            bubbleText = textPaint(this, 12f);
            setContentDescription("Seek bar");
            setFocusable(true);
        }

        /** Colour of the played part and the thumb. */
        void setAccent(int color) {
            accent = color;
            invalidate();
        }

        int getProgress() {
            return progress;
        }

        void setProgress(int value) {
            if (dragging) return;
            progress = Math.max(0, Math.min(MAX, value));
            invalidate();
        }

        void setSecondaryProgress(int value) {
            buffered = Math.max(0, Math.min(MAX, value));
            invalidate();
        }

        /** Each entry is {start, end} as fractions of the duration. */
        void setSegments(List<float[]> fractions) {
            segments = new ArrayList<>(fractions);
            invalidate();
        }

        private float edge() {
            return 9f * density;
        }

        private float xOf(float fraction) {
            return edge() + (getWidth() - 2f * edge()) * fraction;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cy = getHeight() - 14f * density;
            float half = (1.75f + 1.75f * grow) * density;
            drawTrack(canvas, cy, half, 1f, Color.argb(62, 255, 255, 255));
            drawTrack(canvas, cy, half, buffered / (float) MAX, Color.argb(96, 255, 255, 255));
            drawTrack(canvas, cy, half, progress / (float) MAX, accent);
            paint.setColor(Color.rgb(245, 197, 24));
            for (float[] s : segments) canvas.drawRect(xOf(s[0]), cy - half, xOf(s[1]), cy + half, paint);
            float x = xOf(progress / (float) MAX);
            paint.setColor(accent);
            canvas.drawCircle(x, cy, (7f + 2f * grow) * density, paint);
            if (!dragging) return;
            String label = formatter.label(progress);
            float w = bubbleText.measureText(label) + 18f * density;
            float left = Math.max(0f, Math.min(getWidth() - w, x - w / 2f));
            paint.setColor(Color.argb(235, 16, 18, 24));
            canvas.drawRoundRect(new RectF(left, 0f, left + w, 22f * density), 8f * density, 8f * density, paint);
            canvas.drawText(label, left + w / 2f, 15.5f * density, bubbleText);
        }

        private void drawTrack(Canvas canvas, float cy, float half, float fraction, int color) {
            if (fraction <= 0f) return;
            paint.setColor(color);
            canvas.drawRoundRect(new RectF(xOf(0f), cy - half, xOf(fraction), cy + half), half, half, paint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (getWidth() <= 2f * edge()) return false;
            int value = Math.round(MAX * Math.max(0f, Math.min(1f,
                (event.getX() - edge()) / (getWidth() - 2f * edge()))));
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    dragging = true;
                    animateGrow(1f);
                    listener.onScrubStart();
                    move(value);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (dragging) move(value);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!dragging) return true;
                    dragging = false;
                    animateGrow(0f);
                    listener.onScrubStop(progress);
                    return true;
                default:
                    return true;
            }
        }

        private void move(int value) {
            progress = value;
            listener.onScrubMove(value);
            invalidate();
        }

        private void animateGrow(float target) {
            if (animator != null) animator.cancel();
            animator = ValueAnimator.ofFloat(grow, target).setDuration(120L);
            animator.addUpdateListener(a -> {
                grow = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        }

        @Override
        public boolean performAccessibilityAction(int action, Bundle arguments) {
            int step = action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? MAX / 50
                : action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD ? -MAX / 50 : 0;
            if (step == 0) return super.performAccessibilityAction(action, arguments);
            listener.onScrubStart();
            move(Math.max(0, Math.min(MAX, progress + step)));
            listener.onScrubStop(progress);
            return true;
        }
    }

    /** Image subtitles (PGS, DVB), laid out in the same rectangle as the video picture. */
    static final class BitmapCues extends View {
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private List<Cue> cues = Collections.emptyList();

        BitmapCues(Context context) {
            super(context);
        }

        void setCues(List<Cue> next) {
            if (next.isEmpty() && cues.isEmpty()) return;
            cues = next;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            for (Cue cue : cues) {
                Bitmap b = cue.bitmap;
                if (b == null || b.getWidth() <= 0) continue;
                float w = cue.size != Cue.DIMEN_UNSET ? cue.size * getWidth() : b.getWidth();
                float h = cue.bitmapHeight != Cue.DIMEN_UNSET
                    ? cue.bitmapHeight * getHeight() : w * b.getHeight() / b.getWidth();
                float x = cue.position != Cue.DIMEN_UNSET ? cue.position * getWidth() : (getWidth() - w) / 2f;
                float y = cue.line != Cue.DIMEN_UNSET ? cue.line * getHeight() : getHeight() - h;
                if (cue.positionAnchor == Cue.ANCHOR_TYPE_MIDDLE) x -= w / 2f;
                else if (cue.positionAnchor == Cue.ANCHOR_TYPE_END) x -= w;
                if (cue.lineAnchor == Cue.ANCHOR_TYPE_MIDDLE) y -= h / 2f;
                else if (cue.lineAnchor == Cue.ANCHOR_TYPE_END) y -= h;
                canvas.drawBitmap(b, null, new RectF(x, y, x + w, y + h), paint);
            }
        }
    }

    /** Vertical brightness or volume bar. Levels above 1 are the boost range, drawn in amber. */
    static final class Gauge extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text;
        private final float density;
        private String name = "";
        private float level;

        Gauge(Context context) {
            super(context);
            density = getResources().getDisplayMetrics().density;
            text = textPaint(this, 11f);
        }

        void show(String label, float value) {
            name = label;
            level = value;
            setContentDescription(label + " " + Math.round(value * 100f) + " percent");
            setVisibility(VISIBLE);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f;
            paint.setColor(Color.argb(210, 14, 16, 22));
            canvas.drawRoundRect(new RectF(0f, 0f, getWidth(), getHeight()), 16f * density, 16f * density, paint);
            float top = 28f * density;
            float bottom = getHeight() - 28f * density;
            float r = 3f * density;
            paint.setColor(Color.argb(62, 255, 255, 255));
            canvas.drawRoundRect(new RectF(cx - r, top, cx + r, bottom), r, r, paint);
            paint.setColor(level > 1f ? Color.rgb(245, 197, 24) : Color.WHITE);
            float fillTop = bottom - (bottom - top) * Math.min(1f, level);
            canvas.drawRoundRect(new RectF(cx - r, fillTop, cx + r, bottom), r, r, paint);
            canvas.drawText(Math.round(level * 100f) + "%", cx, 18f * density, text);
            canvas.drawText(name, cx, getHeight() - 10f * density, text);
        }
    }

    /** Curved wash on one side of the video showing how far repeated taps have jumped. */
    static final class SeekRipple extends View {
        private final Paint wash = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text;
        private boolean forward;
        private int seconds;
        private final Runnable hide = () -> animate().alpha(0f).setDuration(180L)
            .withEndAction(() -> setVisibility(GONE)).start();

        SeekRipple(Context context) {
            super(context);
            wash.setColor(Color.argb(48, 255, 255, 255));
            text = textPaint(this, 14f);
            setVisibility(GONE);
        }

        void show(boolean toRight, int totalSeconds) {
            forward = toRight;
            seconds = totalSeconds;
            removeCallbacks(hide);
            animate().cancel();
            setAlpha(1f);
            setVisibility(VISIBLE);
            invalidate();
            postDelayed(hide, 700L);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float inner = w * 0.36f;
            Path path = new Path();
            float from = forward ? w : 0f;
            float to = forward ? w - inner : inner;
            float bulge = forward ? to - w * 0.08f : to + w * 0.08f;
            path.moveTo(from, 0f);
            path.lineTo(to, 0f);
            path.quadTo(bulge, h / 2f, to, h);
            path.lineTo(from, h);
            path.close();
            canvas.drawPath(path, wash);
            float cx = forward ? w - inner / 2f : inner / 2f;
            canvas.drawText(forward ? "▶▶" : "◀◀", cx, h / 2f - text.getTextSize() * 0.4f, text);
            canvas.drawText(seconds + " seconds", cx, h / 2f + text.getTextSize(), text);
        }
    }
}
