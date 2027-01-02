package app.tubestream.extension.stremio;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;

/**
 * The TubeStream mark, a play triangle split by an S, and the name set in Unbounded Light
 * (SIL Open Font License) as outlines. Drawn in the artwork's own units: the triangle lies
 * between (320,120) and (810,600).
 */
final class LogoMark {
    static final int CYAN = 0xFF8BE9FF;
    static final int VIOLET = 0xFFA978FF;
    /** Width of the name, at 1000 units per em with the baseline at zero. */
    static final float NAME_WIDTH = 7868;

    private LogoMark() {}

    static Path triangle() {
        Path path = new Path();
        path.moveTo(340, 140);
        path.lineTo(790, 360);
        path.lineTo(340, 580);
        path.close();
        return path;
    }

    /** The triangle with its corners rounded by the 40 unit outline. */
    static Path roundedTriangle() {
        Paint stroke = new Paint();
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(40);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        Path out = new Path();
        stroke.getFillPath(triangle(), out);
        out.op(triangle(), Path.Op.UNION);
        return out;
    }

    private static void wave(Path path) {
        path.cubicTo(530, 285, 420, 240, 420, 310);
        path.cubicTo(420, 375, 550, 345, 550, 415);
        path.cubicTo(550, 485, 440, 450, 420, 610);
    }

    /** The gap that cuts the triangle in two. */
    static Path gap() {
        Path line = new Path();
        line.moveTo(590, 205);
        wave(line);
        Paint stroke = new Paint();
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(46);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        Path out = new Path();
        stroke.getFillPath(line, out);
        return out;
    }

    /** Everything on one side of the cut. */
    static Path side(boolean left) {
        float edge = left ? 0 : 1024;
        Path path = new Path();
        path.moveTo(edge, 0);
        path.lineTo(590, 0);
        path.lineTo(590, 205);
        wave(path);
        path.lineTo(420, 720);
        path.lineTo(edge, 720);
        path.close();
        return path;
    }

    static Shader gradient() {
        return new LinearGradient(340, 140, 790, 580, CYAN, VIOLET, Shader.TileMode.CLAMP);
    }

    /** The finished mark on its dark tile, for a launcher shortcut. */
    static void drawTile(Canvas canvas, int size) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setShader(new LinearGradient(0, 0, size, size, 0xFF281E58, 0xFF0D0B1B, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, size, size, paint);
        float scale = size * 0.44f / 490f;
        canvas.save();
        canvas.translate(size / 2f - size * 0.014f, size / 2f);
        canvas.scale(scale, scale);
        canvas.translate(-565, -360);
        Path mark = roundedTriangle();
        mark.op(gap(), Path.Op.DIFFERENCE);
        paint.setShader(gradient());
        canvas.drawPath(mark, paint);
        canvas.restore();
    }

    static Path name() {
        StringBuilder data = new StringBuilder();
        data.append("M 337 -705 L 431 -705 L 431 0 L 337 0 Z M 15 -750 L 753 -750 L 753 -667 L 15 -667 Z M 1135 13 Q 1058 13 1004 -18 Q 951 -50 922 -110 Q 894 -170 894 -254 L 894 -563 L 986 -563 L 986 -269 Q 986 -169 1031 -118 Q 1076 -66 1162 -66 Q 1223 -66 1268 -94 Q 1313 -121 1338 -171 Q 1363 -221 1363 -287 L 1399 -266 Q 1393 -181 1358 -118 Q 1322 -55 1265 -21 Q 1208 13 1135 13 Z M 1394 0 L 1363 -192 L 1363 -563 L 1455 -563 L 1455 -178 L 1486 0 Z M 1670 -770 L 1762 -770 L 1762 -354 L 1745 -325 L 1745 -240 L 1762 -201 L 1762 0 L 1670 0 Z M 1717 -282 Q 1739 -370 1784 -436 Q 1830 -502 1894 -539 Q 1959 -576 2037 -576 Q 2120 -576 2184 -539 Q 2248 -502 2284 -436 Q 2321 -370 2321 -282 Q 2321 -195 2284 -128 Q 2248 -62 2184 -24 Q 2120 13 2037 13 Q 1959 13 1894 -24 Q 1830 -61 1784 -128 Q 1739 -194 1717 -282 Z M 2227 -282 Q 2227 -346 2200 -395 Q 2174 -444 2128 -472 Q 2081 -499 2022 -499 Q 1962 -499 1912 -472 Q 1861 -444 1822 -395 Q 1783 -346 1757 -282 Q 1783 -218 1822 -169 Q 1861 -120 1912 -92 Q 1962 -65 2022 -65 Q 2081 -65 2128 -92 Q 2174 -120 2200 -169 Q 2227 -218 2227 -282 Z M 2795 13 Q 2698 13 2624 -24 Q 2549 -62 2506 -128 Q 2464 -195 2464 -282 Q 2464 -370 2504 -436 Q 2544 -502 2615 -539 Q 2686 -576 2778 -576 Q 2869 -576 2937 -536 Q 3005 -496 3042 -424 Q 3080 -351 3080 -255 L 2534 -255 L 2534 -328 L 3041 -328 L 2987 -295 Q 2984 -358 2957 -404 Q 2930 -450 2884 -475 Q 2838 -500 2777 -500 Q 2711 -500 2662 -474 Q 2613 -447 2586 -399 Q 2558 -351 2558 -286 Q 2558 -218 2589 -168 Q 2620 -118 2676 -91 Q 2732 -64 2808 -64 Q 2877 -64 2944 -87 Q 3010 -110 3063 -150 L 3063 -78 Q 3011 -36 2939 -12 Q 2867 13 2795 13 Z M 3220 -243 L 3315 -243 Q 3322 -190 3357 -150 Q 3392 -110 3450 -88 Q 3507 -67 3582 -67 Q 3695 -67 3762 -106 Q 3828 -144 3828 -210 Q 3828 -261 3786 -288 Q 3745 -315 3642 -327 L 3497 -345 Q 3360 -361 3300 -410 Q 3240 -460 3240 -544 Q 3240 -611 3280 -660 Q 3320 -710 3392 -736 Q 3465 -763 3562 -763 Q 3659 -763 3734 -734 Q 3810 -704 3854 -652 Q 3899 -599 3903 -528 L 3808 -528 Q 3802 -576 3770 -610 Q 3738 -645 3684 -664 Q 3631 -684 3560 -684 Q 3457 -684 3396 -648 Q 3334 -611 3334 -546 Q 3334 -496 3374 -470 Q 3415 -443 3512 -431 L 3654 -412 Q 3753 -400 3812 -377 Q 3870 -354 3896 -316 Q 3922 -277 3922 -218 Q 3922 -147 3880 -95 Q 3837 -43 3760 -15 Q 3683 13 3581 13 Q 3478 13 3398 -20 Q 3318 -52 3271 -110 Q 3224 -167 3220 -243 Z M 4029 -489 L 4029 -533 L 4153 -556 L 4190 -709 L 4245 -709 L 4245 -563 L 4519 -563 L 4519 -489 L 4245 -489 L 4245 -203 Q 4245 -127 4278 -96 Q 4312 -66 4382 -66 Q 4428 -66 4462 -77 Q 4497 -88 4530 -109 L 4530 -28 Q 4506 -13 4460 0 Q 4413 13 4363 13 Q 4287 13 4240 -14 Q 4194 -40 4174 -86 Q 4153 -131 4153 -189 L 4153 -489 Z M 4663 -563 L 4755 -563 L 4787 -371 L 4787 0 L 4695 0 L 4695 -388 Z M 5086 -565 L 5086 -482 Q 5067 -488 5042 -491 Q 5016 -494 4993 -494 Q 4933 -494 4886 -467 Q 4839 -440 4813 -388 Q 4787 -337 4787 -267 L 4761 -303 Q 4763 -362 4780 -412 Q 4797 -462 4828 -498 Q 4860 -535 4904 -556 Q 4949 -576 5005 -576 Q 5026 -576 5048 -573 Q 5071 -570 5086 -565 Z M 5530 13 Q 5433 13 5358 -24 Q 5284 -62 5242 -128 Q 5199 -195 5199 -282 Q 5199 -370 5239 -436 Q 5279 -502 5350 -539 Q 5421 -576 5513 -576 Q 5604 -576 5672 -536 Q 5740 -496 5778 -424 Q 5815 -351 5815 -255 L 5269 -255 L 5269 -328 L 5776 -328 L 5722 -295 Q 5719 -358 5692 -404 Q 5665 -450 5619 -475 Q 5573 -500 5512 -500 Q 5446 -500 5397 -474 Q 5348 -447 5320 -399 Q 5293 -351 5293 -286 Q 5293 -218 5324 -168 Q 5355 -118 5411 -91 Q 5467 -64 5543 -64 Q 5612 -64 5678 -87 Q 5745 -110 5798 -150 L 5798 -78 Q 5746 -36 5674 -12 Q 5602 13 5530 13 Z M 6524 0 L 6504 -213 L 6529 -282 L 6504 -350 L 6524 -563 L 6618 -563 L 6592 -282 L 6618 0 Z M 6560 -282 Q 6538 -194 6492 -128 Q 6447 -61 6382 -24 Q 6318 13 6240 13 Q 6157 13 6093 -24 Q 6029 -62 5992 -128 Q 5956 -195 5956 -282 Q 5956 -370 5992 -436 Q 6029 -502 6093 -539 Q 6157 -576 6240 -576 Q 6318 -576 6382 -539 Q 6447 -502 6493 -436 Q 6539 -370 6560 -282 Z M 6050 -282 Q 6050 -218 6076 -169 Q 6103 -120 6150 -92 Q 6196 -65 6255 -65 Q 6315 -65 6366 -92");
        data.append(" Q 6416 -120 6456 -169 Q 6495 -218 6520 -282 Q 6495 -346 6456 -395 Q 6416 -444 6366 -472 Q 6315 -499 6255 -499 Q 6196 -499 6150 -472 Q 6103 -444 6076 -395 Q 6050 -346 6050 -282 Z M 6790 -563 L 6882 -563 L 6914 -372 L 6914 0 L 6822 0 L 6822 -385 Z M 7129 -576 Q 7202 -576 7253 -544 Q 7304 -513 7331 -454 Q 7358 -394 7358 -310 L 7358 0 L 7266 0 L 7266 -294 Q 7266 -395 7224 -446 Q 7182 -498 7102 -498 Q 7045 -498 7002 -470 Q 6960 -442 6937 -392 Q 6914 -343 6914 -277 L 6877 -303 Q 6884 -387 6918 -448 Q 6951 -509 7006 -542 Q 7060 -576 7129 -576 Z M 7572 -576 Q 7645 -576 7696 -544 Q 7748 -513 7775 -454 Q 7802 -394 7802 -310 L 7802 0 L 7710 0 L 7710 -294 Q 7710 -395 7668 -446 Q 7626 -498 7546 -498 Q 7489 -498 7446 -470 Q 7404 -442 7381 -392 Q 7358 -343 7358 -277 L 7321 -303 Q 7328 -387 7362 -448 Q 7395 -509 7450 -542 Q 7504 -576 7572 -576 Z");
        String[] token = data.toString().split(" ");
        Path path = new Path();
        int i = 0;
        while (i < token.length) {
            String command = token[i++];
            switch (command) {
                case "M":
                    path.moveTo(num(token[i++]), num(token[i++]));
                    break;
                case "L":
                    path.lineTo(num(token[i++]), num(token[i++]));
                    break;
                case "Q":
                    path.quadTo(num(token[i++]), num(token[i++]), num(token[i++]), num(token[i++]));
                    break;
                case "C":
                    path.cubicTo(num(token[i++]), num(token[i++]), num(token[i++]),
                        num(token[i++]), num(token[i++]), num(token[i++]));
                    break;
                case "Z":
                    path.close();
                    break;
                default:
                    break;
            }
        }
        return path;
    }

    private static float num(String text) {
        return Float.parseFloat(text);
    }
}
