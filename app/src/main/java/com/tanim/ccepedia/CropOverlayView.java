package com.tanim.ccepedia;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * Free-form crop frame drawn over a bitmap that the host ImageView scales with "fit center".
 * The frame lives in bitmap pixel coordinates and is converted to screen coordinates on draw,
 * so the crop result is exact regardless of screen size.
 */
public class CropOverlayView extends View {

    public interface OnCropChanged {
        void onCropChanged(RectF cropInBitmap, boolean valid);
    }

    private static final int NONE = 0, MOVE = 1, TL = 2, TR = 3, BL = 4, BR = 5;
    private static final float HANDLE_DP = 28f;
    private static final float MIN_DP = 48f;

    private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private Bitmap bitmap;
    private final RectF frame = new RectF();
    private final RectF startFrame = new RectF();
    private int mode = NONE;
    private float downX, downY;
    private float handlePx, minPx;
    private OnCropChanged listener;

    public CropOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dimPaint.setColor(0x99000000);
        framePaint.setColor(Color.WHITE);
        framePaint.setStyle(Paint.Style.STROKE);
        framePaint.setStrokeWidth(dp(2));
        handlePaint.setColor(Color.WHITE);
        handlePaint.setStyle(Paint.Style.FILL);
        handlePx = dp(HANDLE_DP);
        minPx = dp(MIN_DP);
    }

    public void setBitmap(Bitmap bmp) {
        this.bitmap = bmp;
        if (bmp != null) {
            float inset = Math.min(bmp.getWidth(), bmp.getHeight()) * 0.08f;
            frame.set(inset, inset, bmp.getWidth() - inset, bmp.getHeight() - inset);
        }
        invalidate();
    }

    public void setOnCropChanged(OnCropChanged l) {
        this.listener = l;
    }

    public RectF getCropInBitmap() {
        return new RectF(frame);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    /** Screen-space rectangle the bitmap occupies under FIT_CENTER scaling. */
    private RectF imageBounds() {
        RectF r = new RectF();
        if (bitmap == null || getWidth() == 0 || getHeight() == 0) return r;
        float scale = Math.min((float) getWidth() / bitmap.getWidth(),
                (float) getHeight() / bitmap.getHeight());
        float w = bitmap.getWidth() * scale;
        float h = bitmap.getHeight() * scale;
        float left = (getWidth() - w) / 2f;
        float top = (getHeight() - h) / 2f;
        r.set(left, top, left + w, top + h);
        return r;
    }

    private float scaleFactor() {
        if (bitmap == null || getWidth() == 0) return 1f;
        return Math.min((float) getWidth() / bitmap.getWidth(),
                (float) getHeight() / bitmap.getHeight());
    }

    /** Bitmap coords -> screen coords. */
    private RectF frameOnScreen() {
        RectF bounds = imageBounds();
        float s = scaleFactor();
        return new RectF(bounds.left + frame.left * s, bounds.top + frame.top * s,
                bounds.left + frame.right * s, bounds.top + frame.bottom * s);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bitmap == null) return;
        RectF f = frameOnScreen();

        // Dim everything outside the crop frame.
        canvas.drawRect(0, 0, getWidth(), f.top, dimPaint);
        canvas.drawRect(0, f.bottom, getWidth(), getHeight(), dimPaint);
        canvas.drawRect(0, f.top, f.left, f.bottom, dimPaint);
        canvas.drawRect(f.right, f.top, getWidth(), f.bottom, dimPaint);

        canvas.drawRect(f, framePaint);

        // Corner grips.
        float r = handlePx / 2f;
        canvas.drawCircle(f.left, f.top, r, handlePaint);
        canvas.drawCircle(f.right, f.top, r, handlePaint);
        canvas.drawCircle(f.left, f.bottom, r, handlePaint);
        canvas.drawCircle(f.right, f.bottom, r, handlePaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (bitmap == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                downX = e.getX();
                downY = e.getY();
                startFrame.set(frame);
                mode = hitTest(downX, downY);
                return mode != NONE;
            }
            case MotionEvent.ACTION_MOVE: {
                if (mode == NONE) return false;
                float s = scaleFactor();
                float dx = (e.getX() - downX) / s;
                float dy = (e.getY() - downY) / s;
                applyDrag(dx, dy);
                invalidate();
                if (listener != null) listener.onCropChanged(new RectF(frame), true);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                mode = NONE;
                return true;
            }
        }
        return false;
    }

    private int hitTest(float x, float y) {
        RectF f = frameOnScreen();
        float tol = handlePx;
        if (Math.abs(x - f.left) < tol && Math.abs(y - f.top) < tol) return TL;
        if (Math.abs(x - f.right) < tol && Math.abs(y - f.top) < tol) return TR;
        if (Math.abs(x - f.left) < tol && Math.abs(y - f.bottom) < tol) return BL;
        if (Math.abs(x - f.right) < tol && Math.abs(y - f.bottom) < tol) return BR;
        if (f.contains(x, y)) return MOVE;
        return NONE;
    }

    private void applyDrag(float dx, float dy) {
        float w = bitmap.getWidth();
        float h = bitmap.getHeight();
        float minW = minPx / scaleFactor();
        switch (mode) {
            case MOVE: {
                float newLeft = startFrame.left + dx;
                float newTop = startFrame.top + dy;
                float maxLeft = w - startFrame.width();
                float maxTop = h - startFrame.height();
                newLeft = Math.max(0, Math.min(newLeft, maxLeft));
                newTop = Math.max(0, Math.min(newTop, maxTop));
                frame.set(newLeft, newTop, newLeft + startFrame.width(), newTop + startFrame.height());
                break;
            }
            case TL:
                frame.set(clamp(startFrame.left + dx, 0, startFrame.right - minW),
                        clamp(startFrame.top + dy, 0, startFrame.bottom - minW),
                        startFrame.right, startFrame.bottom);
                break;
            case TR:
                frame.set(startFrame.left,
                        clamp(startFrame.top + dy, 0, startFrame.bottom - minW),
                        clamp(startFrame.right + dx, startFrame.left + minW, w), startFrame.bottom);
                break;
            case BL:
                frame.set(clamp(startFrame.left + dx, 0, startFrame.right - minW),
                        startFrame.top, startFrame.right,
                        clamp(startFrame.bottom + dy, startFrame.top + minW, h));
                break;
            case BR:
                frame.set(startFrame.left, startFrame.top,
                        clamp(startFrame.right + dx, startFrame.left + minW, w),
                        clamp(startFrame.bottom + dy, startFrame.top + minW, h));
                break;
        }
    }

    private float clamp(float v, float lo, float hi) {
        return v < lo ? lo : Math.min(v, hi);
    }
}
