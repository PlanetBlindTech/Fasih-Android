package org.pbt.fasih;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.SeekBar;
import androidx.core.view.ViewCompat;

import androidx.appcompat.widget.AppCompatSeekBar;

public class LabeledSeekBar extends AppCompatSeekBar {

    private String labelText = "";
    private Paint textPaint;
    private Rect textBounds = new Rect();
    /** What a screen reader's "increase" and "decrease" change the slider by. */
    private static final int STEP = 5;
    private OnSeekBarChangeListener client;
    /** False while the views it is made from are still being set up. */
    private boolean ready;

    public LabeledSeekBar(Context context) {
        super(context);
        init(context, null);
    }

    public LabeledSeekBar(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context, attrs);
    }

    public LabeledSeekBar(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context, attrs);
    }

    private void init(Context context, AttributeSet attrs) {
        textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(spToPx(16));
        textPaint.setFakeBoldText(true);

        if (attrs != null) {
            int[] attrsArray = new int[] { android.R.attr.text, android.R.attr.contentDescription };
            TypedArray ta = context.obtainStyledAttributes(attrs, attrsArray);
            String text = ta.getString(0);
            String contentDesc = ta.getString(1);
            if (text != null && !text.isEmpty()) {
                setLabelText(text);
            } else if (contentDesc != null && !contentDesc.isEmpty()) {
                setLabelText(contentDesc);
            }
            ta.recycle();
        }
        super.setOnSeekBarChangeListener(new OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                sayValue();
                if (client != null) {
                    client.onProgressChanged(bar, value, fromUser);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                if (client != null) {
                    client.onStartTrackingTouch(bar);
                }
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                if (client != null) {
                    client.onStopTrackingTouch(bar);
                }
            }
        });
        ready = true;
        sayValue();
    }

    @Override
    public void setOnSeekBarChangeListener(OnSeekBarChangeListener listener) {
        client = listener;
    }

    /**
     * The value a screen reader says: the setting itself (normal speed is 100%), not how far along the slider it is.
     * The speed and pitch sliders start at 50%, the others at 0.
     */
    static int percentOf(int progress, boolean startsAtHalf) {
        return startsAtHalf ? progress + 50 : progress;
    }

    /** The slider after "increase" or "decrease": to the next multiple of the step, so round values are always reached. */
    static int stepped(int progress, boolean up, int max) {
        int next = up ? (progress / STEP + 1) * STEP : (progress + STEP - 1) / STEP * STEP - STEP;
        return Math.max(0, Math.min(max, next));
    }

    private boolean startsAtHalf() {
        int id = getId();
        return id == R.id.seek_speed || id == R.id.seek_pitch || id == R.id.seek_cv_speed || id == R.id.seek_cv_pitch;
    }

    private void sayValue() {
        if (!ready) {
            return;
        }
        java.text.NumberFormat percent = java.text.NumberFormat.getPercentInstance(
                getResources().getConfiguration().locale);
        ViewCompat.setStateDescription(this, percent.format(percentOf(getProgress(), startsAtHalf()) / 100.0));
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle arguments) {
        boolean up = action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
        if (!up && action != AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
            return super.performAccessibilityAction(action, arguments);
        }
        int next = stepped(getProgress(), up, getMax());
        if (!isEnabled() || next == getProgress()) {
            return false;
        }
        setProgress(next);
        if (client != null) {
            client.onProgressChanged(this, next, true);     // the user's change: it is saved
        }
        return true;
    }

    public void setLabelText(String label) {
        this.labelText = label != null ? label : "";
        setContentDescription(this.labelText);
        invalidate();
    }

    @Override
    protected synchronized void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (labelText != null && !labelText.isEmpty()) {
            float x = getWidth() / 2f;
            textPaint.getTextBounds(labelText, 0, labelText.length(), textBounds);
            float y = (getHeight() / 2f) + (textBounds.height() / 2f) - textBounds.bottom;

            textPaint.setStyle(Paint.Style.STROKE);
            textPaint.setStrokeWidth(dpToPx(3));
            textPaint.setColor(Color.argb(220, 15, 23, 42));
            canvas.drawText(labelText, x, y, textPaint);

            textPaint.setStyle(Paint.Style.FILL);
            textPaint.setColor(Color.WHITE);
            canvas.drawText(labelText, x, y, textPaint);
        }
    }

    private float spToPx(float sp) {
        return sp * getResources().getDisplayMetrics().scaledDensity;
    }

    private float dpToPx(float dp) {
        return dp * getResources().getDisplayMetrics().density;
    }
}
