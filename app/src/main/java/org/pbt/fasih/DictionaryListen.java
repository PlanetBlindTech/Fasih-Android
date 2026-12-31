package org.pbt.fasih;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;

import java.util.Locale;

/** The "Listen" button of the dictionary dialog: says the correction as it will be read once saved. */
final class DictionaryListen implements View.OnClickListener, View.OnAttachStateChangeListener {
    private final Context context;
    private final EditText reading;
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextToSpeech tts;
    private boolean ready;
    private boolean wanted;

    private DictionaryListen(Context context, EditText reading) {
        this.context = context.getApplicationContext();
        this.reading = reading;
    }

    static void bind(View dialogView) {
        final View button = dialogView.findViewById(R.id.btn_listen_reading);
        final EditText reading = dialogView.findViewById(R.id.et_replacement);
        if (button == null || reading == null) {
            return;
        }
        DictionaryListen listen = new DictionaryListen(dialogView.getContext(), reading);
        button.setOnClickListener(listen);
        button.setEnabled(!listen.text().isEmpty());
        reading.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                button.setEnabled(!s.toString().trim().isEmpty());
            }
        });
        // the dialog closed, whatever closed it: the speech engine is let go
        dialogView.addOnAttachStateChangeListener(listen);
    }

    private String text() {
        return reading.getText() == null ? "" : reading.getText().toString().trim();
    }

    @Override
    public void onClick(View v) {
        if (tts != null) {
            if (ready) {
                speak();
            } else {
                wanted = true;
            }
            return;
        }
        wanted = true;
        final TextToSpeech[] made = new TextToSpeech[1];
        made[0] = new TextToSpeech(context, status -> main.post(() -> {
            if (tts == null || tts != made[0]) {
                return;                                 // closed while the engine was starting
            }
            if (status != TextToSpeech.SUCCESS || !arabic(tts)) {
                release();                              // the next press tries again
                failed();
                return;
            }
            ready = true;
            if (wanted) {
                wanted = false;
                speak();
            }
        }), context.getPackageName());
        tts = made[0];
    }

    private static boolean arabic(TextToSpeech tts) {
        try {
            return tts.setLanguage(new Locale("ara")) >= TextToSpeech.LANG_AVAILABLE
                    || tts.setLanguage(new Locale("ar")) >= TextToSpeech.LANG_AVAILABLE;
        } catch (Throwable t) {
            return false;
        }
    }

    private void speak() {
        String text = text();
        if (text.isEmpty()) {
            return;
        }
        boolean said = false;
        try {
            Bundle params = new Bundle();
            params.putBoolean(RHVoiceService.KEY_PARAM_READING, true);
            tts.setSpeechRate(1.0f);
            tts.setPitch(1.0f);
            said = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "dictionary_reading") == TextToSpeech.SUCCESS;
        } catch (Throwable t) {
            android.util.Log.w("Fasih.DictionaryListen", "The correction was not said", t);
        }
        if (!said) {
            release();
            failed();
        }
    }

    private void failed() {
        Toast.makeText(context, R.string.err_tts_init_failed, Toast.LENGTH_LONG).show();
    }

    private void release() {
        ready = false;
        wanted = false;
        if (tts != null) {
            try {
                tts.shutdown();
            } catch (Throwable ignored) {
            }
            tts = null;
        }
    }

    @Override
    public void onViewAttachedToWindow(View v) {
    }

    @Override
    public void onViewDetachedFromWindow(View v) {
        release();
    }
}
