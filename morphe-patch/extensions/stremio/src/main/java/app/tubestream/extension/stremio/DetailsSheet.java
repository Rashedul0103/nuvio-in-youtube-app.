package app.tubestream.extension.stremio;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ScrollView;

/**
 * The details page: artwork on top and a card over it. Pulling the card down reveals the
 * rating, synopsis and genres lying behind it.
 */
final class DetailsSheet extends FrameLayout {
    interface OnOpenChanged {
        void onOpenChanged(boolean open);
    }

    private final View hero;
    private final View art;
    private final View detail;
    private final View card;
    private final View handle;
    private final ScrollView body;
    private final int slop;
    private final float density;

    private OnOpenChanged listener;
    private ValueAnimator animator;
    private float offset;
    private boolean open;
    private boolean tracking;
    private boolean dragging;
    private boolean onHandle;
    private float downX;
    private float downY;
    private float dragStartY;
    private float dragStartOffset;

    DetailsSheet(Context context, View hero, View art, View detail, View card, View handle, ScrollView body) {
        super(context);
        this.hero = hero;
        this.art = art;
        this.detail = detail;
        this.card = card;
        this.handle = handle;
        this.body = body;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        density = context.getResources().getDisplayMetrics().density;
        addView(hero, new LayoutParams(LayoutParams.MATCH_PARENT, 0));
        addView(detail, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        addView(card, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    void setOnOpenChanged(OnOpenChanged listener) {
        this.listener = listener;
    }

    /** Sets the state without animating, for redraws of the same page. */
    void restore(boolean wasOpen) {
        open = wasOpen;
        requestLayout();
    }

    void toggle() {
        snap(!open);
    }

    void close() {
        if (open || offset > 0f) snap(false);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        // The page's scroll view first measures without a limit. Asking for nothing then makes
        // it measure again with exactly the screen height, which is what this page fills.
        if (MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED) {
            setMeasuredDimension(MeasureSpec.getSize(widthSpec), 0);
            return;
        }
        int height = MeasureSpec.getSize(heightSpec);
        int top = Math.round(height * 0.35f);
        hero.getLayoutParams().height = top + dp(34);
        ((LayoutParams) detail.getLayoutParams()).topMargin = top;
        ((LayoutParams) card.getLayoutParams()).topMargin = top;
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (!dragging && (animator == null || !animator.isRunning())) {
            apply(open ? maxOffset() : 0f);
        }
    }

    private float maxOffset() {
        return Math.max(0, Math.min(detail.getHeight(), card.getHeight() - dp(110)));
    }

    private void apply(float value) {
        float max = maxOffset();
        offset = Math.max(0f, Math.min(max, value));
        card.setTranslationY(offset);
        detail.setClipBounds(new Rect(0, 0, detail.getWidth(), Math.round(offset)));
        detail.setImportantForAccessibility(offset > 0f
            ? IMPORTANT_FOR_ACCESSIBILITY_AUTO : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        float scale = 1f + (max > 0f ? offset / max : 0f) * 0.07f;
        art.setScaleX(scale);
        art.setScaleY(scale);
    }

    private void snap(boolean target) {
        open = target;
        if (listener != null) listener.onOpenChanged(target);
        if (animator != null) animator.cancel();
        animator = ValueAnimator.ofFloat(offset, target ? maxOffset() : 0f);
        animator.setDuration(460);
        animator.setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f));
        animator.addUpdateListener(a -> apply((float) a.getAnimatedValue()));
        animator.start();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float cardTop = card.getTop() + offset;
                tracking = event.getY() >= cardTop;
                onHandle = tracking && event.getY() <= cardTop + handle.getHeight();
                dragging = false;
                downX = event.getRawX();
                downY = event.getRawY();
                return false;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!tracking) return false;
                float dx = event.getRawX() - downX;
                float dy = event.getRawY() - downY;
                if (Math.abs(dx) > Math.abs(dy)) {
                    // Sideways: leave it to the chip rows
                    if (Math.abs(dx) > slop) tracking = false;
                    return false;
                }
                if (Math.abs(dy) < slop) return false;
                if (offset > 0f || onHandle || (dy > 0 && body.getScrollY() <= 0)) {
                    startDrag(event.getRawY());
                    return true;
                }
                tracking = false;
                return false;
            }
            default:
                return false;
        }
    }

    private void startDrag(float rawY) {
        if (animator != null) animator.cancel();
        dragging = true;
        dragStartY = rawY;
        dragStartOffset = offset;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!dragging) return super.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_MOVE) {
            apply(dragStartOffset + event.getRawY() - dragStartY);
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            dragging = false;
            tracking = false;
            float moved = offset - dragStartOffset;
            snap(Math.abs(moved) > dp(40) ? moved > 0 : dragStartOffset > 0);
        }
        return true;
    }

    private int dp(int value) {
        return Math.round(value * density);
    }
}
