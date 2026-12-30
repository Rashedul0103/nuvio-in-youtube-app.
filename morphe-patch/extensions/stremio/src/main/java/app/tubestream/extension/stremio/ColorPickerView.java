package app.tubestream.extension.stremio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/** A shade square with a hue strip under it. Drawn by hand, so no library or XML is needed. */
final class ColorPickerView extends View {
    interface Listener {
        void onColor(int color);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] hsv = new float[3];
    private final float density;
    private final Listener listener;
    private final RectF square = new RectF();
    private final RectF strip = new RectF();
    private Shader white;
    private Shader black;
    private Shader hues;
    private boolean draggingStrip;

    ColorPickerView(Context context, int color, Listener listener) {
        super(context);
        this.listener = listener;
        density = context.getResources().getDisplayMetrics().density;
        Color.colorToHSV(color, hsv);
        setContentDescription("Color picker. Shades above, hues below.");
    }

    /** Moves the markers to a colour chosen elsewhere, such as a typed code. */
    void setColor(int color) {
        Color.colorToHSV(color, hsv);
        invalidate();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), Math.round(220 * density));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        float edge = 12f * density;
        square.set(edge, edge, w - edge, h - 58f * density);
        strip.set(edge, h - 36f * density, w - edge, h - 12f * density);
        white = new LinearGradient(square.left, 0, square.right, 0,
            Color.WHITE, 0x00FFFFFF, Shader.TileMode.CLAMP);
        black = new LinearGradient(0, square.top, 0, square.bottom,
            0x00000000, Color.BLACK, Shader.TileMode.CLAMP);
        int[] wheel = new int[7];
        for (int i = 0; i < wheel.length; i++) {
            wheel[i] = Color.HSVToColor(new float[]{i * 60f % 360f, 1f, 1f});
        }
        hues = new LinearGradient(strip.left, 0, strip.right, 0, wheel, null, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float corner = 10f * density;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(Color.HSVToColor(new float[]{hsv[0], 1f, 1f}));
        canvas.drawRoundRect(square, corner, corner, paint);
        paint.setColor(Color.BLACK);
        paint.setShader(white);
        canvas.drawRoundRect(square, corner, corner, paint);
        paint.setShader(black);
        canvas.drawRoundRect(square, corner, corner, paint);
        paint.setShader(hues);
        canvas.drawRoundRect(strip, corner, corner, paint);
        paint.setShader(null);
        marker(canvas, square.left + hsv[1] * square.width(), square.top + (1f - hsv[2]) * square.height());
        marker(canvas, strip.left + hsv[0] / 360f * strip.width(), strip.centerY());
    }

    private void marker(Canvas canvas, float x, float y) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(4f * density);
        paint.setColor(Color.BLACK);
        canvas.drawCircle(x, y, 10f * density, paint);
        paint.setStrokeWidth(2f * density);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(x, y, 10f * density, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (square.isEmpty()) return false;
        if (action == MotionEvent.ACTION_DOWN) {
            draggingStrip = event.getY() > square.bottom + 10f * density;
            // The dialog must not scroll while a finger is choosing a colour
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
            if (draggingStrip) {
                hsv[0] = Math.min(359.9f, 360f * fraction(event.getX(), strip.left, strip.width()));
            } else {
                hsv[1] = fraction(event.getX(), square.left, square.width());
                hsv[2] = 1f - fraction(event.getY(), square.top, square.height());
            }
            listener.onColor(Color.HSVToColor(hsv));
            invalidate();
        }
        return true;
    }

    private static float fraction(float value, float start, float length) {
        return Math.max(0f, Math.min(1f, (value - start) / length));
    }
}
