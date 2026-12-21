package org.hologram.messenger.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

/**
 * Two-page folder pager with Apollo-style smooth slide + slight scale/fade transitions.
 * It never allocates new pages during a gesture; both pages are reused and swapped on commit.
 */
public final class FolderPagerLayout extends FrameLayout {

    public interface Listener {
        /** Populate the idle page for the requested direction (+1 next, -1 previous). */
        boolean onPrepareIncoming(int direction);
        /** Signed progress in folder positions, e.g. selectedIndex + delta. */
        void onDragProgress(int direction, float progress);
        /** Fired after the incoming page has fully taken over. */
        void onPageSwitched(int direction);
        void onSwipeCancelled();
    }

    private static final int FLING_VELOCITY = 700;

    private final int touchSlop;
    private Listener listener;
    private View active;
    private View idle;
    private boolean tracking;
    private boolean dragging;
    private boolean animating;
    private boolean incomingReady;
    private int direction;
    private float downX;
    private float downY;
    private VelocityTracker velocityTracker;
    private ValueAnimator animator;
    private boolean cancelling;

    public FolderPagerLayout(Context context) {
        this(context, null);
    }

    public FolderPagerLayout(Context context, android.util.AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public FolderPagerLayout(Context context, android.util.AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setWillNotDraw(true);
    }

    @Override
    public void requestDisallowInterceptTouchEvent(boolean disallowIntercept) {
        // Keep receiving MOVE events so horizontal folder swipes can start over the chat ListView.
        if (dragging || animating) super.requestDisallowInterceptTouchEvent(disallowIntercept);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setPages(View activePage, View idlePage) {
        cancelMotion(false);
        removeAllViews();
        active = activePage;
        idle = idlePage;
        if (active != null) addView(active, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        if (idle != null) addView(idle, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        resetPages();
    }

    public View getActivePage() { return active; }
    public View getIdlePage() { return idle; }
    public boolean isAnimating() { return animating; }
    public boolean isDragging() { return dragging; }

    private void resetPages() {
        if (active != null) {
            active.setVisibility(View.VISIBLE);
            active.setTranslationX(0f);
            active.setTranslationY(0f);
            active.setAlpha(1f);
            active.setScaleX(1f);
            active.setScaleY(1f);
            active.setLayerType(View.LAYER_TYPE_NONE, null);
        }
        if (idle != null) {
            idle.setVisibility(View.INVISIBLE);
            idle.setTranslationX(0f);
            idle.setTranslationY(0f);
            idle.setAlpha(1f);
            idle.setScaleX(1f);
            idle.setScaleY(1f);
            idle.setLayerType(View.LAYER_TYPE_NONE, null);
        }
    }

    private void prepareDragTransforms() {
        int width = getWidth();
        int height = getHeight();
        if (active != null) {
            active.setPivotX(width / 2f);
            active.setPivotY(height / 2f);
            active.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }
        if (idle != null && incomingReady) {
            idle.setPivotX(width / 2f);
            idle.setPivotY(height / 2f);
            idle.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            idle.setVisibility(View.VISIBLE);
            idle.setTranslationX((float) direction * width);
            idle.setAlpha(0.35f);
            idle.setScaleX(0.94f);
            idle.setScaleY(0.94f);
        }
    }

    private void applyTransforms(float activeX, float idleX, float progress) {
        float p = Math.max(0f, Math.min(1f, progress));
        if (active != null) {
            active.setTranslationX(activeX);
            active.setAlpha(1f - 0.14f * p);
            float scale = 1f - 0.04f * p;
            active.setScaleX(scale);
            active.setScaleY(scale);
        }
        if (idle != null && incomingReady) {
            idle.setTranslationX(idleX);
            idle.setAlpha(0.35f + 0.65f * p);
            float scale = 0.94f + 0.06f * p;
            idle.setScaleX(scale);
            idle.setScaleY(scale);
        }
    }

    private void updateDrag(float dx) {
        int width = Math.max(1, getWidth());
        if (!incomingReady) {
            if (active != null) active.setTranslationX(dx * 0.28f);
            if (listener != null) listener.onDragProgress(direction, 0f);
            return;
        }
        float progress = Math.max(0f, Math.min(1f, Math.abs(dx) / width));
        float idleX = dx + direction * width;
        applyTransforms(dx, idleX, progress);
        if (listener != null) listener.onDragProgress(direction, direction * progress);
    }

    private void beginDrag(int dir, boolean ready) {
        direction = dir;
        incomingReady = ready;
        dragging = true;
        prepareDragTransforms();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (animating || !isEnabled()) return false;
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (ev.getPointerCount() > 1) return false;
            downX = ev.getX();
            downY = ev.getY();
            tracking = true;
            dragging = false;
            incomingReady = false;
            if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
            else velocityTracker.clear();
            velocityTracker.addMovement(ev);
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE && tracking && !dragging) {
            float x = ev.getX();
            float y = ev.getY();
            float dx = x - downX;
            float dy = y - downY;
            if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                int dir = dx < 0 ? 1 : -1;
                boolean ready = listener != null && listener.onPrepareIncoming(dir);
                tracking = false;
                beginDrag(dir, ready);
                updateDrag(dx);
                addOrTrack(ev);
                return true;
            }
            if (Math.abs(dy) > touchSlop && Math.abs(dy) > Math.abs(dx) * 1.25f) {
                tracking = false;
                recycleVelocity();
            }
            return false;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            tracking = false;
            recycleVelocity();
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (animating) return true;
        int action = ev.getActionMasked();
        if (!dragging) {
            if (action == MotionEvent.ACTION_DOWN) {
                downX = ev.getX();
                downY = ev.getY();
                tracking = true;
                if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
                else velocityTracker.clear();
                velocityTracker.addMovement(ev);
                return true;
            }
            if (action == MotionEvent.ACTION_MOVE && tracking) {
                addOrTrack(ev);
                float x = ev.getX();
                float y = ev.getY();
                float dx = x - downX;
                float dy = y - downY;
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                    int dir = dx < 0 ? 1 : -1;
                    boolean ready = listener != null && listener.onPrepareIncoming(dir);
                    tracking = false;
                    beginDrag(dir, ready);
                    updateDrag(dx);
                    return true;
                }
                if (Math.abs(dy) > touchSlop * 2f && Math.abs(dy) > Math.abs(dx) * 1.25f) {
                    tracking = false;
                    recycleVelocity();
                }
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                tracking = false;
                recycleVelocity();
                return true;
            }
            return true;
        }
        if (ev.getPointerCount() > 1) {
            finishDrag(false);
            return true;
        }
        addOrTrack(ev);
        float x = ev.getX();
        float y = ev.getY();
        switch (action) {
            case MotionEvent.ACTION_MOVE: {
                float dx = x - downX;
                float dy = y - downY;
                if (direction > 0) dx = Math.min(0f, dx);
                else dx = Math.max(0f, dx);
                // If the finger reverses direction, keep resistance instead of jumping.
                if (Math.abs(dy) > Math.abs(dx) * 2f && Math.abs(dy) > touchSlop * 2f) {
                    // still allow horizontal drag; do nothing special
                }
                updateDrag(dx);
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                float dx = x - downX;
                if (direction > 0) dx = Math.min(0f, dx);
                else dx = Math.max(0f, dx);
                float forwardVelocity = 0f;
                if (velocityTracker != null) {
                    velocityTracker.computeCurrentVelocity(1000);
                    float vx = velocityTracker.getXVelocity();
                    forwardVelocity = -vx * direction;
                }
                boolean fling = forwardVelocity > FLING_VELOCITY;
                boolean farEnough = Math.abs(dx) > getWidth() * 0.22f;
                boolean commit = action == MotionEvent.ACTION_UP && incomingReady
                        && (farEnough || (fling && forwardVelocity > 0f));
                // Allow a very quick flick even when the delta is still small.
                if (action == MotionEvent.ACTION_UP && incomingReady && fling && Math.abs(dx) > touchSlop * 2) {
                    commit = true;
                }
                recycleVelocity();
                finishDrag(commit);
                break;
            }
            default:
                break;
        }
        return true;
    }

    private void addOrTrack(MotionEvent ev) {
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
        velocityTracker.addMovement(ev);
    }

    private void recycleVelocity() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private void finishDrag(boolean commit) {
        dragging = false;
        animating = true;
        int width = Math.max(1, getWidth());
        float currentActiveX = active == null ? 0f : active.getTranslationX();
        float currentIdleX = idle == null ? 0f : idle.getTranslationX();
        float startProgress = incomingReady
                ? Math.max(0f, Math.min(1f, Math.abs(currentActiveX) / width)) : 0f;
        float targetActiveX = commit ? -direction * width : 0f;
        float targetIdleX = commit ? 0f : direction * width;
        float animStartProgress = startProgress;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(commit ? 230L : 170L);
        animator.setInterpolator(new DecelerateInterpolator(1.7f));
        animator.addUpdateListener(anim -> {
            float f = (float) anim.getAnimatedValue();
            float activeX = currentActiveX + (targetActiveX - currentActiveX) * f;
            float idleX = currentIdleX + (targetIdleX - currentIdleX) * f;
            float visualProgress = commit
                    ? animStartProgress + (1f - animStartProgress) * f
                    : animStartProgress * (1f - f);
            applyTransforms(activeX, idleX, visualProgress);
            if (listener != null) listener.onDragProgress(direction, direction * visualProgress);
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                animator = null;
                animating = false;
                if (cancelling) {
                    cancelling = false;
                    resetPages();
                    return;
                }
                if (commit) completeSwitch();
                else cancelSwitch();
            }
        });
        animator.start();
    }

    private void completeSwitch() {
        View oldActive = active;
        View newActive = idle;
        active = newActive;
        idle = oldActive;
        if (oldActive != null) {
            oldActive.setVisibility(View.INVISIBLE);
            oldActive.setTranslationX(0f);
            oldActive.setAlpha(1f);
            oldActive.setScaleX(1f);
            oldActive.setScaleY(1f);
            oldActive.setLayerType(View.LAYER_TYPE_NONE, null);
        }
        if (newActive != null) {
            newActive.setVisibility(View.VISIBLE);
            newActive.setTranslationX(0f);
            newActive.setAlpha(1f);
            newActive.setScaleX(1f);
            newActive.setScaleY(1f);
            newActive.setLayerType(View.LAYER_TYPE_NONE, null);
        }
        incomingReady = false;
        dragging = false;
        if (listener != null) listener.onPageSwitched(direction);
    }

    private void cancelSwitch() {
        incomingReady = false;
        dragging = false;
        resetPages();
        if (listener != null) listener.onSwipeCancelled();
    }

    /**
     * Animates a prepared idle page into place (used for folder tab taps).
     * The caller must populate the idle page before calling this.
     */
    public boolean animateToPrepared(int dir) {
        if (animating || dragging || active == null || idle == null) return false;
        direction = dir;
        incomingReady = true;
        prepareDragTransforms();
        int width = Math.max(1, getWidth());
        updateDrag(0f);
        // Start fully offset on the incoming side.
        applyTransforms(0f, (float) dir * width, 0f);
        animating = true;
        float targetActiveX = -dir * width;
        float targetIdleX = 0f;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(250L);
        animator.setInterpolator(new DecelerateInterpolator(1.7f));
        animator.addUpdateListener(anim -> {
            float f = (float) anim.getAnimatedValue();
            float activeX = targetActiveX * f;
            float idleX = targetIdleX + (float) dir * width * (1f - f);
            applyTransforms(activeX, idleX, f);
            if (listener != null) listener.onDragProgress(dir, dir * f);
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                animator = null;
                animating = false;
                if (cancelling) {
                    cancelling = false;
                    resetPages();
                    return;
                }
                completeSwitch();
            }
        });
        animator.start();
        return true;
    }

    /** Cancels any drag or animation and restores the active page. */
    public void cancelMotion(boolean notify) {
        boolean hadMotion = dragging || animating;
        boolean wasIncoming = incomingReady;
        dragging = false;
        tracking = false;
        recycleVelocity();
        if (animator != null) {
            cancelling = true;
            animator.cancel();
            animator = null;
        }
        cancelling = false;
        animating = false;
        incomingReady = false;
        resetPages();
        if (notify && hadMotion && wasIncoming && listener != null) listener.onSwipeCancelled();
    }
}
