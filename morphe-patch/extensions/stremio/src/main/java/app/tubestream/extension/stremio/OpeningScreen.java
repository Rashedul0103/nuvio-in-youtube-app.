package app.tubestream.extension.stremio;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;

/**
 * The opening animation: the two halves of the mark come together, fill like a liquid and make
 * room for the name. It stays, spinner turning, until the home screen behind it is ready.
 * A tap skips it.
 */
final class OpeningScreen extends View {
    interface Readiness {
        boolean ready();
    }

    /** When the animation itself has played out. */
    private static final long PLAYED_MS = 3100;
    /** Never stays longer than this, whatever the network is doing. */
    private static final long LIMIT_MS = 10000;

    private final Readiness readiness;
    private final Runnable onGone;
    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();

    private final Path triangle = LogoMark.triangle();
    private final Path rounded = LogoMark.roundedTriangle();
    private final Path gapped;
    private final Path[] piece = new Path[2];
    private final Path[] liquidArea = new Path[2];
    private final Path liquid = new Path();
    private final Path name = LogoMark.name();

    private final PathInterpolator joinEase = new PathInterpolator(0.65f, 0f, 0.25f, 1f);
    private final PathInterpolator fillEase = new PathInterpolator(0.45f, 0f, 0.35f, 1f);
    private final PathInterpolator openEase = new PathInterpolator(0.65f, 0f, 0.2f, 1f);
    private final PathInterpolator easeOut = new PathInterpolator(0f, 0f, 0.58f, 1f);
    private final PathInterpolator easeInOut = new PathInterpolator(0.42f, 0f, 0.58f, 1f);

    private final long started = SystemClock.uptimeMillis();
    private long lastFrame;
    private long played;
    private long lastCheck;
    private boolean ready;
    private boolean leaving;
    private Shader background;
    private final Runnable limit = this::leave;

    OpeningScreen(Context context, Readiness readiness, Runnable onGone) {
        super(context);
        this.readiness = readiness;
        this.onGone = onGone;
        density = context.getResources().getDisplayMetrics().density;
        setContentDescription("Loading TubeStream");
        setClickable(true);
        setOnClickListener(v -> leave());

        Path gap = LogoMark.gap();
        gapped = new Path(rounded);
        gapped.op(gap, Path.Op.DIFFERENCE);
        for (int i = 0; i < 2; i++) {
            piece[i] = new Path(gapped);
            piece[i].op(LogoMark.side(i == 0), Path.Op.INTERSECT);
            liquidArea[i] = new Path(piece[i]);
            liquidArea[i].op(triangle, Path.Op.INTERSECT);
        }
        // A wavy surface, eight half waves long, with the liquid below it
        liquid.moveTo(-100, 130);
        for (int i = 0; i < 8; i++) {
            liquid.rQuadTo(75, i % 2 == 0 ? -36 : 36, 150, 0);
        }
        liquid.lineTo(1100, 700);
        liquid.lineTo(-100, 700);
        liquid.close();
        // Without system animations, show the finished picture
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) played = PLAYED_MS;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        postDelayed(limit, LIMIT_MS);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(limit);
        super.onDetachedFromWindow();
    }

    private void leave() {
        if (leaving) return;
        leaving = true;
        removeCallbacks(limit);
        animate().alpha(0f).setDuration(320).withEndAction(() -> {
            if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this);
        }).start();
        if (onGone != null) onGone.run();
    }

    /** Where this frame stands in a step that starts at "from" and lasts "length". */
    private float step(long from, long length) {
        return Math.max(0f, Math.min(1f, (played - from) / (float) length));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        if (w <= 0 || h <= 0) return;
        background = new RadialGradient(0, 0, 1,
            new int[]{0xFF221A4E, 0xFF100D26, 0xFF06050D}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        matrix.setScale(w * 1.2f, h * 0.8f);
        matrix.postTranslate(w * 0.5f, h * 0.38f);
        background.setLocalMatrix(matrix);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        // Startup work can stall a frame; the animation waits for it instead of jumping ahead
        if (lastFrame != 0) played += Math.min(50, now - lastFrame);
        lastFrame = now;

        paint.reset();
        paint.setAntiAlias(true);
        paint.setDither(true);
        paint.setShader(background);
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        paint.setShader(null);

        float opening = openEase.getInterpolation(step(2100, 800));
        float nameWidth = LogoMark.NAME_WIDTH * 0.0248f;
        float fit = Math.min(1f, (getWidth() / density - 32f) / (84f + 16f + nameWidth));
        float dp = density * fit;
        float markWidth = 84f * dp;
        float markHeight = markWidth * 500f / 550f;
        float rowCenter = getHeight() / 2f - (52f + 24f) * dp / 2f;
        float revealed = (16f + nameWidth) * dp * opening;
        float left = getWidth() / 2f - (markWidth + revealed) / 2f;

        drawGlow(canvas, left + markWidth / 2f, rowCenter, markWidth);

        canvas.save();
        canvas.translate(left, rowCenter - markHeight / 2f);
        canvas.scale(markWidth / 550f, markWidth / 550f);
        canvas.translate(-290, -110);
        drawMark(canvas);
        canvas.restore();

        if (opening > 0f) {
            canvas.save();
            float textStart = left + markWidth;
            canvas.clipRect(textStart, rowCenter - markHeight, textStart + revealed, rowCenter + markHeight);
            float size = 24.8f * dp;
            canvas.translate(textStart + 16f * dp, rowCenter + size * 0.36f);
            canvas.scale(size / 1000f, size / 1000f);
            paint.setColor(0xFFF2F0FF);
            paint.setAlpha(Math.round(255 * opening));
            canvas.drawPath(name, paint);
            canvas.restore();
        }

        float spinner = step(2800, 400);
        if (spinner > 0f) {
            float cx = getWidth() / 2f;
            float cy = rowCenter + markHeight / 2f + 64f * dp;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f * dp);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(0xFF9BB4FF);
            paint.setAlpha(Math.round(255 * spinner));
            canvas.drawArc(new RectF(cx - 11f * dp, cy - 11f * dp, cx + 11f * dp, cy + 11f * dp),
                (now % 800) * 360f / 800f - 135f, 90f, false, paint);
        }

        if (leaving) return;
        if (now - lastCheck > 150) {
            lastCheck = now;
            // Ask early, so posters are already being fetched while the animation plays
            ready = readiness == null || readiness.ready();
        }
        if ((played >= PLAYED_MS && ready) || now - started >= LIMIT_MS) leave();
        else postInvalidateOnAnimation();
    }

    private void drawGlow(Canvas canvas, float x, float y, float markWidth) {
        float p = easeOut.getInterpolation(step(1800, 1400));
        if (p <= 0f) return;
        float radius = markWidth * (0.7f + 0.3f * p);
        paint.setShader(new RadialGradient(x, y, radius, 0x3D828CFF, 0x00828CFF, Shader.TileMode.CLAMP));
        paint.setAlpha(Math.round(255 * p));
        canvas.drawCircle(x, y, radius, paint);
        paint.setShader(null);
        paint.setAlpha(255);
    }

    private void drawMark(Canvas canvas) {
        float join = joinEase.getInterpolation(step(100, 1000));
        float rise = fillEase.getInterpolation(step(900, 1200));
        float full = step(1900, 400);
        for (int i = 0; i < 2; i++) {
            float side = i == 0 ? -1f : 1f;
            canvas.save();
            canvas.translate(70f * side * (1f - join), 130f * side * (1f - join));

            if (full < 1f) {
                // The empty glass: a faint fill and outline
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xFFFFFFFF);
                paint.setAlpha(Math.round(255 * 0.07f * join));
                canvas.drawPath(piece[i], paint);
                canvas.save();
                canvas.clipPath(piece[i]);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(40);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setShader(LogoMark.gradient());
                paint.setAlpha(Math.round(255 * 0.45f * join));
                canvas.drawPath(triangle, paint);
                canvas.restore();

                canvas.save();
                canvas.clipPath(liquidArea[i]);
                canvas.translate(-300f * (1f - rise), 480f * (1f - rise));
                paint.setStyle(Paint.Style.FILL);
                paint.setAlpha(Math.round(255 * join));
                canvas.drawPath(liquid, paint);
                canvas.restore();
            }
            if (full > 0f) {
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(LogoMark.gradient());
                paint.setAlpha(Math.round(255 * full));
                canvas.drawPath(piece[i], paint);
            }
            paint.setShader(null);
            paint.setAlpha(255);
            canvas.restore();
        }

        float shine = easeInOut.getInterpolation(step(2300, 800));
        if (shine > 0f && shine < 1f) {
            float x = 300f - 400f + 1100f * shine;
            canvas.save();
            canvas.clipPath(gapped);
            canvas.clipPath(triangle);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(x, 0, x + 140, 0,
                new int[]{0x00FFFFFF, 0x99FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(x, 80, x + 140, 640, paint);
            paint.setShader(null);
            canvas.restore();
        }
    }
}
