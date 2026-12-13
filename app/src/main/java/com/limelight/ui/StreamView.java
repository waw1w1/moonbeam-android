package com.limelight.ui;

import android.annotation.TargetApi;
import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

public class StreamView extends SurfaceView {
    private double desiredAspectRatio;
    private InputCallbacks inputCallbacks;
    private boolean imeEnabled;
    private StreamInputConnection imeConnection;

    public void setDesiredAspectRatio(double aspectRatio) {
        this.desiredAspectRatio = aspectRatio;
    }

    public void setInputCallbacks(InputCallbacks callbacks) {
        this.inputCallbacks = callbacks;
    }

    public void setImeEnabled(boolean enabled) {
        imeEnabled = enabled;
        if (!enabled) imeConnection = null;
    }

    public boolean hasImeConnection() {
        return imeConnection != null;
    }

    @Override
    public boolean onCheckIsTextEditor() {
        return imeEnabled && inputCallbacks != null;
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
        if (!onCheckIsTextEditor()) return null;
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE;
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_FLAG_NO_EXTRACT_UI |
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        outAttrs.initialSelStart = outAttrs.initialSelEnd = 0;
        imeConnection = new StreamInputConnection();
        return imeConnection;
    }

    private final class StreamInputConnection extends BaseInputConnection {
        StreamInputConnection() {
            // Compose locally so the host only receives text explicitly committed by the IME.
            super(StreamView.this, true);
        }

        @Override
        public boolean commitText(CharSequence text, int newCursorPosition) {
            if (imeConnection != this || inputCallbacks == null) return false;
            if (text.length() != 0 && !inputCallbacks.commitImeText(text.toString())) return false;
            Editable content = getEditable();
            removeComposingSpans(content);
            content.clear();
            return true;
        }

        @Override
        public boolean deleteSurroundingText(int beforeLength, int afterLength) {
            if (imeConnection != this || inputCallbacks == null) return false;
            if (getEditable().length() == 0 && beforeLength == 1 && afterLength == 0) {
                return inputCallbacks.sendImeBackspace();
            }
            return super.deleteSurroundingText(beforeLength, afterLength);
        }

        @Override
        public boolean deleteSurroundingTextInCodePoints(int beforeLength, int afterLength) {
            if (imeConnection != this || inputCallbacks == null) return false;
            if (getEditable().length() == 0 && beforeLength == 1 && afterLength == 0) {
                return inputCallbacks.sendImeBackspace();
            }
            return super.deleteSurroundingTextInCodePoints(beforeLength, afterLength);
        }

        @Override
        public boolean sendKeyEvent(KeyEvent event) {
            return imeConnection == this && super.sendKeyEvent(event);
        }

        @Override
        public void closeConnection() {
            if (imeConnection == this) imeConnection = null;
            super.closeConnection();
        }
    }

    public StreamView(Context context) {
        super(context);
    }

    public StreamView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public StreamView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public StreamView(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // If no fixed aspect ratio has been provided, simply use the default onMeasure() behavior
        if (desiredAspectRatio == 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }

        // Based on code from: https://www.buzzingandroid.com/2012/11/easy-measuring-of-custom-views-with-specific-aspect-ratio/
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        int heightSize = MeasureSpec.getSize(heightMeasureSpec);

        int measuredHeight, measuredWidth;
        if (widthSize > heightSize * desiredAspectRatio) {
            measuredHeight = heightSize;
            measuredWidth = (int)(measuredHeight * desiredAspectRatio);
        } else {
            measuredWidth = widthSize;
            measuredHeight = (int)(measuredWidth / desiredAspectRatio);
        }

        setMeasuredDimension(measuredWidth, measuredHeight);
    }

    @Override
    public boolean onKeyPreIme(int keyCode, KeyEvent event) {
        // This callbacks allows us to override dumb IME behavior like when
        // Samsung's default keyboard consumes Shift+Space.
        if (inputCallbacks != null) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (inputCallbacks.handleKeyDown(event)) {
                    return true;
                }
            }
            else if (event.getAction() == KeyEvent.ACTION_UP) {
                if (inputCallbacks.handleKeyUp(event)) {
                    return true;
                }
            }
        }

        return super.onKeyPreIme(keyCode, event);
    }

    public interface InputCallbacks {
        boolean handleKeyUp(KeyEvent event);
        boolean handleKeyDown(KeyEvent event);
        boolean commitImeText(String text);
        boolean sendImeBackspace();
    }
}
