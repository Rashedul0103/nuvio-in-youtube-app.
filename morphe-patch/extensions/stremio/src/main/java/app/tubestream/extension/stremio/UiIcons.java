package app.tubestream.extension.stremio;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** Vector icons drawn in code on a 24x24 grid, so the app needs no icon resources or fonts. */
public final class UiIcons {
    private UiIcons() {}

    public static Drawable get(final String name, final int color) {
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            {
                paint.setColor(color);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
            }

            @Override
            public void draw(Canvas canvas) {
                float w = getBounds().width();
                float h = getBounds().height();
                if (w <= 0f || h <= 0f) return;
                float scale = Math.min(w, h) / 24f;
                canvas.save();
                canvas.translate(getBounds().left + (w - 24f * scale) * 0.5f,
                    getBounds().top + (h - 24f * scale) * 0.5f);
                canvas.scale(scale, scale);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.9f);
                paintIcon(name, canvas, paint);
                canvas.restore();
            }

            @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
            @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    private static Path poly(boolean close, float... xy) {
        Path p = new Path();
        p.moveTo(xy[0], xy[1]);
        for (int i = 2; i + 1 < xy.length; i += 2) p.lineTo(xy[i], xy[i + 1]);
        if (close) p.close();
        return p;
    }

    private static void fill(Canvas c, Paint p, Path path) {
        p.setStyle(Paint.Style.FILL_AND_STROKE);
        c.drawPath(path, p);
        p.setStyle(Paint.Style.STROKE);
    }

    private static void dot(Canvas c, Paint p, float x, float y, float r) {
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(x, y, r, p);
        p.setStyle(Paint.Style.STROKE);
    }

    private static void arrowArc(Canvas c, Paint p, boolean forward) {
        c.drawArc(new RectF(4f, 5f, 20f, 21f), forward ? -60f : -120f, forward ? -300f : 300f, false, p);
        if (forward) c.drawPath(poly(false, 13f, 2f, 16.5f, 5.5f, 13f, 8.5f), p);
        else c.drawPath(poly(false, 11f, 2f, 7.5f, 5.5f, 11f, 8.5f), p);
        p.setStyle(Paint.Style.FILL);
        p.setTextSize(7.5f);
        p.setTextAlign(Paint.Align.CENTER);
        p.setFakeBoldText(true);
        c.drawText("10", 12f, 15.8f, p);
        p.setStyle(Paint.Style.STROKE);
    }

    private static void paintIcon(String name, Canvas c, Paint p) {
        switch (name) {
            case "play":
                fill(c, p, poly(true, 8f, 5.5f, 18.5f, 12f, 8f, 18.5f));
                break;
            case "pause":
                p.setStrokeWidth(3.4f);
                c.drawLine(8f, 6f, 8f, 18f, p);
                c.drawLine(16f, 6f, 16f, 18f, p);
                break;
            case "back":
                c.drawLine(4f, 12f, 20f, 12f, p);
                c.drawPath(poly(false, 10.5f, 5.5f, 4f, 12f, 10.5f, 18.5f), p);
                break;
            case "chevron":
                c.drawPath(poly(false, 9f, 6f, 15f, 12f, 9f, 18f), p);
                break;
            case "check":
                c.drawPath(poly(false, 4.5f, 12.5f, 9.5f, 17.5f, 19.5f, 6.5f), p);
                break;
            case "bookmark":
                c.drawPath(poly(true, 6f, 4f, 18f, 4f, 18f, 20.5f, 12f, 16f, 6f, 20.5f), p);
                break;
            case "bookmark_fill":
                fill(c, p, poly(true, 6f, 4f, 18f, 4f, 18f, 20.5f, 12f, 16f, 6f, 20.5f));
                break;
            case "home":
                c.drawPath(poly(true, 3.5f, 10.5f, 12f, 3.5f, 20.5f, 10.5f, 20.5f, 20.5f, 3.5f, 20.5f), p);
                c.drawPath(poly(false, 9.5f, 20.5f, 9.5f, 14f, 14.5f, 14f, 14.5f, 20.5f), p);
                break;
            case "home_fill":
                fill(c, p, poly(true, 3.5f, 10.5f, 12f, 3.5f, 20.5f, 10.5f, 20.5f, 20.5f, 14.5f, 20.5f,
                    14.5f, 14f, 9.5f, 14f, 9.5f, 20.5f, 3.5f, 20.5f));
                break;
            case "search":
                c.drawCircle(11f, 11f, 6.8f, p);
                c.drawLine(16f, 16f, 20.5f, 20.5f, p);
                break;
            case "settings":
                c.drawCircle(12f, 12f, 3f, p);
                c.drawCircle(12f, 12f, 6.8f, p);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4.0;
                    c.drawLine(12f + (float) Math.cos(a) * 6.9f, 12f + (float) Math.sin(a) * 6.9f,
                        12f + (float) Math.cos(a) * 9.4f, 12f + (float) Math.sin(a) * 9.4f, p);
                }
                break;
            case "settings_fill": {
                Path gear = new Path();
                gear.setFillType(Path.FillType.EVEN_ODD);
                gear.addCircle(12f, 12f, 7.2f, Path.Direction.CW);
                gear.addCircle(12f, 12f, 3.1f, Path.Direction.CW);
                p.setStyle(Paint.Style.FILL);
                c.drawPath(gear, p);
                p.setStyle(Paint.Style.STROKE);
                float oldW = p.getStrokeWidth();
                p.setStrokeWidth(3.0f);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4.0;
                    c.drawLine(12f + (float) Math.cos(a) * 6.5f, 12f + (float) Math.sin(a) * 6.5f,
                        12f + (float) Math.cos(a) * 9.4f, 12f + (float) Math.sin(a) * 9.4f, p);
                }
                p.setStrokeWidth(oldW);
                break;
            }
            case "palette":
                c.drawCircle(12f, 12f, 8.5f, p);
                dot(c, p, 8.3f, 10f, 1.4f);
                dot(c, p, 12f, 7.6f, 1.4f);
                dot(c, p, 15.7f, 10f, 1.4f);
                dot(c, p, 14.5f, 15.5f, 2f);
                break;
            case "puzzle":
                c.drawRoundRect(new RectF(4f, 4f, 10.5f, 10.5f), 1.5f, 1.5f, p);
                c.drawRoundRect(new RectF(4f, 13.5f, 10.5f, 20f), 1.5f, 1.5f, p);
                c.drawRoundRect(new RectF(13.5f, 13.5f, 20f, 20f), 1.5f, 1.5f, p);
                c.drawLine(16.8f, 3.8f, 16.8f, 10.8f, p);
                c.drawLine(13.3f, 7.3f, 20.3f, 7.3f, p);
                break;
            case "cloud": {
                Path cloud = new Path();
                cloud.moveTo(7f, 18.5f);
                cloud.cubicTo(2f, 18.5f, 2f, 11f, 6.8f, 10.8f);
                cloud.cubicTo(7.5f, 4.5f, 16f, 4.5f, 17.2f, 10.3f);
                cloud.cubicTo(22.5f, 10f, 22.5f, 18.5f, 17f, 18.5f);
                cloud.close();
                c.drawPath(cloud, p);
                break;
            }
            case "cloud_fill": {
                Path cloud = new Path();
                cloud.moveTo(7f, 18.5f);
                cloud.cubicTo(2f, 18.5f, 2f, 11f, 6.8f, 10.8f);
                cloud.cubicTo(7.5f, 4.5f, 16f, 4.5f, 17.2f, 10.3f);
                cloud.cubicTo(22.5f, 10f, 22.5f, 18.5f, 17f, 18.5f);
                cloud.close();
                fill(c, p, cloud);
                break;
            }
            case "play_circle":
                c.drawCircle(12f, 12f, 8.8f, p);
                fill(c, p, poly(true, 10f, 8.5f, 15.5f, 12f, 10f, 15.5f));
                break;
            case "captions":
                c.drawRoundRect(new RectF(3f, 5f, 21f, 19f), 3f, 3f, p);
                c.drawLine(6.5f, 14.8f, 11f, 14.8f, p);
                c.drawLine(14f, 14.8f, 17.5f, 14.8f, p);
                c.drawLine(6.5f, 11.3f, 8.5f, 11.3f, p);
                c.drawLine(11.5f, 11.3f, 17.5f, 11.3f, p);
                break;
            case "audio":
                c.drawPath(poly(false, 9.5f, 17f, 9.5f, 5.5f, 19f, 3.8f, 19f, 15f), p);
                c.drawCircle(7f, 17f, 2.5f, p);
                c.drawCircle(16.5f, 15f, 2.5f, p);
                break;
            case "storage":
                c.drawOval(new RectF(4.5f, 3.5f, 19.5f, 8.5f), p);
                c.drawLine(4.5f, 6f, 4.5f, 18f, p);
                c.drawLine(19.5f, 6f, 19.5f, 18f, p);
                c.drawArc(new RectF(4.5f, 9.5f, 19.5f, 14.5f), 0f, 180f, false, p);
                c.drawArc(new RectF(4.5f, 15.5f, 19.5f, 20.5f), 0f, 180f, false, p);
                break;
            case "filter":
                c.drawLine(4f, 7f, 20f, 7f, p);
                c.drawLine(7f, 12f, 17f, 12f, p);
                c.drawLine(10f, 17f, 14f, 17f, p);
                break;
            case "link":
                c.drawCircle(12f, 12f, 8.5f, p);
                c.drawPath(poly(false, 9f, 15f, 15f, 9f), p);
                c.drawPath(poly(false, 10f, 9f, 15f, 9f, 15f, 14f), p);
                break;
            case "download":
                c.drawLine(12f, 4f, 12f, 14.5f, p);
                c.drawPath(poly(false, 7.5f, 10.5f, 12f, 15f, 16.5f, 10.5f), p);
                c.drawPath(poly(false, 4.5f, 18f, 4.5f, 20f, 19.5f, 20f, 19.5f, 18f), p);
                break;
            case "more":
                dot(c, p, 12f, 5.5f, 1.8f);
                dot(c, p, 12f, 12f, 1.8f);
                dot(c, p, 12f, 18.5f, 1.8f);
                break;
            case "replay10":
                arrowArc(c, p, false);
                break;
            case "forward10":
                arrowArc(c, p, true);
                break;
            case "skip_next":
                fill(c, p, poly(true, 6f, 6f, 15f, 12f, 6f, 18f));
                c.drawLine(18f, 6f, 18f, 18f, p);
                break;
            case "fullscreen":
                c.drawPath(poly(false, 4f, 9f, 4f, 4f, 9f, 4f), p);
                c.drawPath(poly(false, 15f, 4f, 20f, 4f, 20f, 9f), p);
                c.drawPath(poly(false, 20f, 15f, 20f, 20f, 15f, 20f), p);
                c.drawPath(poly(false, 9f, 20f, 4f, 20f, 4f, 15f), p);
                break;
            case "fullscreen_exit":
                c.drawPath(poly(false, 9f, 4f, 9f, 9f, 4f, 9f), p);
                c.drawPath(poly(false, 20f, 9f, 15f, 9f, 15f, 4f), p);
                c.drawPath(poly(false, 15f, 20f, 15f, 15f, 20f, 15f), p);
                c.drawPath(poly(false, 4f, 15f, 9f, 15f, 9f, 20f), p);
                break;
            case "user":
                c.drawCircle(12f, 8.2f, 3.8f, p);
                c.drawArc(new RectF(4.8f, 14.2f, 19.2f, 25f), 195f, 150f, false, p);
                break;
            case "star":
                c.drawPath(poly(true,
                    12f, 3.5f, 14.6f, 8.8f, 20.5f, 9.6f, 16.2f, 13.7f, 17.3f, 19.5f,
                    12f, 16.7f, 6.7f, 19.5f, 7.8f, 13.7f, 3.5f, 9.6f, 9.4f, 8.8f), p);
                break;
            case "star_fill":
                fill(c, p, poly(true,
                    12f, 3.5f, 14.6f, 8.8f, 20.5f, 9.6f, 16.2f, 13.7f, 17.3f, 19.5f,
                    12f, 16.7f, 6.7f, 19.5f, 7.8f, 13.7f, 3.5f, 9.6f, 9.4f, 8.8f));
                break;
            case "sync":
                c.drawArc(new RectF(4.5f, 4.5f, 19.5f, 19.5f), -135f, 115f, false, p);
                c.drawPath(poly(false, 15.8f, 3.5f, 18.2f, 7.2f, 14.2f, 8.2f), p);
                c.drawArc(new RectF(4.5f, 4.5f, 19.5f, 19.5f), 45f, 115f, false, p);
                c.drawPath(poly(false, 8.2f, 20.5f, 5.8f, 16.8f, 9.8f, 15.8f), p);
                break;
            case "layers":
                c.drawPath(poly(true, 12f, 4f, 20.5f, 8.5f, 12f, 13f, 3.5f, 8.5f), p);
                c.drawPath(poly(false, 3.5f, 12.5f, 12f, 17f, 20.5f, 12.5f), p);
                c.drawPath(poly(false, 3.5f, 16.2f, 12f, 20.7f, 20.5f, 16.2f), p);
                break;
            case "lock":
                c.drawRoundRect(new RectF(5.5f, 10.5f, 18.5f, 20.5f), 2f, 2f, p);
                c.drawArc(new RectF(8f, 4f, 16f, 13.5f), 180f, 180f, false, p);
                dot(c, p, 12f, 15.5f, 1.3f);
                break;
            case "unlock":
                c.drawRoundRect(new RectF(5.5f, 10.5f, 18.5f, 20.5f), 2f, 2f, p);
                c.drawArc(new RectF(8f, 4f, 16f, 13.5f), 180f, 145f, false, p);
                dot(c, p, 12f, 15.5f, 1.3f);
                break;
            case "moon": {
                Path moon = new Path();
                moon.addArc(new RectF(5f, 4f, 19.5f, 20f), 75f, 240f);
                moon.cubicTo(11f, 10f, 12f, 15f, 18f, 16f);
                c.drawPath(moon, p);
                break;
            }
            case "aspect":
                c.drawRoundRect(new RectF(3f, 5.5f, 21f, 18.5f), 2f, 2f, p);
                c.drawPath(poly(false, 6.5f, 11.5f, 6.5f, 8.8f, 9.2f, 8.8f), p);
                c.drawPath(poly(false, 17.5f, 12.5f, 17.5f, 15.2f, 14.8f, 15.2f), p);
                break;
            case "update":
                c.drawCircle(12f, 12f, 8.5f, p);
                c.drawLine(12f, 8f, 12f, 15.2f, p);
                c.drawPath(poly(false, 8.5f, 12.2f, 12f, 15.7f, 15.5f, 12.2f), p);
                break;
            case "trash":
                c.drawLine(5f, 7f, 19f, 7f, p);
                c.drawPath(poly(false, 9.5f, 7f, 9.5f, 4.5f, 14.5f, 4.5f, 14.5f, 7f), p);
                c.drawPath(poly(false, 7f, 7f, 8f, 20f, 16f, 20f, 17f, 7f), p);
                break;
            case "info":
                c.drawCircle(12f, 12f, 8.8f, p);
                c.drawLine(12f, 11f, 12f, 16.5f, p);
                dot(c, p, 12f, 7.6f, 1.1f);
                break;
            case "copy":
                c.drawRoundRect(new RectF(9f, 9f, 20f, 20f), 2f, 2f, p);
                c.drawPath(poly(false, 5f, 15f, 4f, 15f, 4f, 4f, 15f, 4f, 15f, 5f), p);
                break;
            case "refresh":
                c.drawArc(new RectF(4f, 4f, 20f, 20f), -45f, 300f, false, p);
                c.drawPath(poly(false, 19.5f, 4f, 19.5f, 9.5f, 14f, 9.5f), p);
                break;
            case "shield_check": {
                Path shield = new Path();
                shield.moveTo(12f, 3f);
                shield.lineTo(19.5f, 6f);
                shield.lineTo(19.5f, 12f);
                shield.cubicTo(19.5f, 16.8f, 15.8f, 19.8f, 12f, 21f);
                shield.cubicTo(8.2f, 19.8f, 4.5f, 16.8f, 4.5f, 12f);
                shield.lineTo(4.5f, 6f);
                shield.close();
                c.drawPath(shield, p);
                c.drawPath(poly(false, 9f, 12.2f, 11.2f, 14.4f, 15.2f, 10f), p);
                break;
            }
            case "upload":
                c.drawLine(12f, 15f, 12f, 4f, p);
                c.drawPath(poly(false, 7.5f, 8.5f, 12f, 4f, 16.5f, 8.5f), p);
                c.drawPath(poly(false, 4.5f, 16.5f, 4.5f, 20f, 19.5f, 20f, 19.5f, 16.5f), p);
                break;
            case "zap":
                c.drawPath(poly(true, 13f, 2.8f, 4.5f, 13.5f, 11.5f, 13.5f, 11f, 21.2f, 19.5f, 10.5f, 12.5f, 10.5f), p);
                break;
            case "clock":
                c.drawCircle(12f, 12f, 8.5f, p);
                c.drawPath(poly(false, 12f, 7.2f, 12f, 12f, 15.6f, 14f), p);
                break;
            case "history":
                c.drawArc(new RectF(4f, 4f, 20f, 20f), -135f, 275f, false, p);
                c.drawPath(poly(false, 4f, 4f, 4f, 9f, 9f, 9f), p);
                c.drawPath(poly(false, 12f, 7.5f, 12f, 12f, 15.3f, 13.8f), p);
                break;
            case "alert":
                c.drawPath(poly(true, 12f, 3.8f, 20.5f, 19.2f, 3.5f, 19.2f), p);
                c.drawLine(12f, 9.5f, 12f, 14f, p);
                dot(c, p, 12f, 16.8f, 1.0f);
                break;
            case "doc":
                c.drawPath(poly(true, 6f, 3.5f, 14.5f, 3.5f, 18.5f, 7.5f, 18.5f, 20.5f, 6f, 20.5f), p);
                c.drawPath(poly(false, 14.5f, 3.5f, 14.5f, 7.5f, 18.5f, 7.5f), p);
                c.drawLine(9f, 12.5f, 15.5f, 12.5f, p);
                c.drawLine(9f, 16f, 15.5f, 16f, p);
                break;
            case "logout":
                c.drawPath(poly(false, 9.5f, 20f, 5.5f, 20f, 5.5f, 4f, 9.5f, 4f), p);
                c.drawPath(poly(false, 15.5f, 16.5f, 20f, 12f, 15.5f, 7.5f), p);
                c.drawLine(20f, 12f, 9.5f, 12f, p);
                break;
            case "key":
                c.drawCircle(7.5f, 16f, 4.2f, p);
                c.drawLine(10.5f, 13f, 19.5f, 4f, p);
                c.drawPath(poly(false, 15.8f, 7.7f, 18.6f, 10.5f), p);
                c.drawPath(poly(false, 18.2f, 5.3f, 20.6f, 7.7f), p);
                break;
            case "chevron_up":
                c.drawPath(poly(false, 6f, 15f, 12f, 9f, 18f, 15f), p);
                break;
            case "chevron_down":
                c.drawPath(poly(false, 6f, 9f, 12f, 15f, 18f, 9f), p);
                break;
            case "sort":
                c.drawPath(poly(false, 3.5f, 16f, 7.5f, 20f, 11.5f, 16f), p);
                c.drawLine(7.5f, 20f, 7.5f, 4f, p);
                c.drawPath(poly(false, 20.5f, 8f, 16.5f, 4f, 12.5f, 8f), p);
                c.drawLine(16.5f, 4f, 16.5f, 20f, p);
                break;
            case "server":
                c.drawRoundRect(new RectF(3f, 3f, 21f, 10f), 2f, 2f, p);
                c.drawRoundRect(new RectF(3f, 14f, 21f, 21f), 2f, 2f, p);
                dot(c, p, 7f, 6.5f, 0.9f);
                dot(c, p, 7f, 17.5f, 0.9f);
                break;
            case "send":
                c.drawPath(poly(true, 22f, 2f, 15f, 22f, 11f, 13f, 2f, 9f), p);
                c.drawLine(22f, 2f, 11f, 13f, p);
                break;
            case "close":
                c.drawLine(18f, 6f, 6f, 18f, p);
                c.drawLine(6f, 6f, 18f, 18f, p);
                break;
            default: // "movie"
                c.drawRoundRect(new RectF(3.5f, 5f, 20.5f, 19f), 2.5f, 2.5f, p);
                fill(c, p, poly(true, 10f, 9f, 15f, 12f, 10f, 15f));
                break;
        }
    }
}
