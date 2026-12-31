package org.pbt.fasih;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Locale;

/**
 * "Advanced settings" of a neural voice: how much noise is taken out of its sound, how fast the model itself may speak
 * before its sound is sped up instead, and whether a clause is made whole before it is heard. Each voice keeps its own.
 * Those of the Tiny Voca voices are how lively they are, their dialect, and who reads English; all of these voices share them.
 */
public class NeuralSettingsActivity extends AppCompatActivity {
    private static final String EXTRA_VOICE = "org.pbt.fasih.extra.NEURAL_VOICE";

    static Intent intentFor(Context context, NeuralVoices.Spec voice) {
        return new Intent(context, NeuralSettingsActivity.class).putExtra(EXTRA_VOICE, voice.id);
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_neural_settings);
        final NeuralVoices.Spec voice = NeuralVoices.find(getIntent() != null ? getIntent().getStringExtra(EXTRA_VOICE) : null);
        if (voice == null) {
            finish();
            return;
        }
        MaterialToolbar toolbar = findViewById(R.id.settings_toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            toolbar.setTitle(R.string.advanced_settings_title);
            toolbar.setNavigationOnClickListener(v -> finish());
        }
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);

        SeekBar denoise = findViewById(R.id.seek_neural_denoise);
        denoise.setProgress(NeuralVoices.denoise(this, voice));
        denoise.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int value, boolean fromUser) {
                if (fromUser) {
                    prefs.edit().putInt(NeuralVoices.key(voice, NeuralVoices.DENOISE), value).apply();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        final TextView pace = findViewById(R.id.tv_neural_max_pace_value);
        pace.setText(paceLabel(NeuralVoices.maxPace(this, voice)));
        View card = findViewById(R.id.card_neural_max_pace);
        card.setOnClickListener(v -> {
            final CharSequence[] labels = new CharSequence[11];
            for (int i = 0; i < labels.length; i++) {
                labels[i] = paceLabel(10 + i);
            }
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.neural_max_pace_title)
                    .setSingleChoiceItems(labels, NeuralVoices.maxPace(this, voice) - 10, (dialog, which) -> {
                        prefs.edit().putInt(NeuralVoices.key(voice, NeuralVoices.MAX_PACE), 10 + which).apply();
                        pace.setText(labels[which]);
                        dialog.dismiss();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        });

        if (voice.tiny != null) {
            findViewById(R.id.card_neural_whole).setVisibility(View.GONE);      // it is always made whole
            bindTiny(voice, prefs);
        }
        if (voice.phonon != null && voice.arabic) {
            bindPhononMarks(voice, prefs);
        }
        if (voice.phonon != null || voice.tiny != null) {   // the model has neither a vocoder's noise nor a pace of its own
            findViewById(R.id.card_neural_denoise).setVisibility(View.GONE);
            card.setVisibility(View.GONE);
        }

        KhaledLetters.bind(this, voice.id);

        CompoundButton whole = findViewById(R.id.switch_neural_whole);
        whole.setChecked(NeuralVoices.whole(this, voice));
        whole.setOnCheckedChangeListener((button, checked) ->
                prefs.edit().putBoolean(NeuralVoices.key(voice, NeuralVoices.WHOLE), checked).apply());
    }

    /** Where the vowels come from: the same for all the Arabic Phonon voices, or each its own ({@link NeuralVoices#placeOf}). */
    private void bindPhononMarks(final NeuralVoices.Spec voice, final SharedPreferences prefs) {
        View card = findViewById(R.id.card_tiny_marks);
        card.setVisibility(View.VISIBLE);
        ((TextView) findViewById(R.id.tv_tiny_marks_title)).setText(R.string.phonon_marks_title);
        ((TextView) findViewById(R.id.tv_tiny_marks_desc)).setText(R.string.phonon_marks_desc);
        final TextView value = findViewById(R.id.tv_tiny_marks_value);
        final CharSequence[] labels = {getString(R.string.rule_default_suffix, getString(R.string.phonon_marks_diacritizer)),
                getString(R.string.phonon_marks_own)};
        value.setText(labels[NeuralVoices.MARKS_OWN.equals(NeuralVoices.phononMarks(this, voice)) ? 1 : 0]);
        card.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.phonon_marks_title)
                .setSingleChoiceItems(labels, NeuralVoices.MARKS_OWN.equals(NeuralVoices.phononMarks(this, voice)) ? 1 : 0, (dialog, which) -> {
                    prefs.edit().putString(NeuralVoices.placeOf(this, voice, NeuralVoices.PHONON_MARKS), which == 1 ? NeuralVoices.MARKS_OWN : NeuralVoices.MARKS_DIACRITIZER).apply();
                    value.setText(labels[which]);
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show());
    }

    private static final String[] MARKS = {NeuralVoices.MARKS_OWN, NeuralVoices.MARKS_BOTH, NeuralVoices.MARKS_DIACRITIZER};
    private static final int[] MARKS_LABELS = {R.string.tiny_marks_own, R.string.tiny_marks_both, R.string.tiny_marks_diacritizer};

    private String marksLabel(int i) {
        return i == 0 ? getString(R.string.rule_default_suffix, getString(MARKS_LABELS[0])) : getString(MARKS_LABELS[i]);
    }

    private int chosenMarks(NeuralVoices.Spec voice) {
        return java.util.Arrays.asList(MARKS).indexOf(NeuralVoices.dialectMarks(this, voice));
    }

    /** The settings of the Tiny Voca voices, the same for all of them or each its own; each is shown for the voices that it changes. */
    private void bindTiny(final NeuralVoices.Spec voice, final SharedPreferences prefs) {
        findViewById(R.id.card_tiny_liveliness).setVisibility(voice.tiny.hasLiveliness() ? View.VISIBLE : View.GONE);
        SeekBar liveliness = findViewById(R.id.seek_tiny_liveliness);
        liveliness.setProgress(NeuralVoices.liveliness(this, voice));
        liveliness.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int value, boolean fromUser) {
                if (fromUser) {
                    prefs.edit().putInt(NeuralVoices.placeOf(NeuralSettingsActivity.this, voice, NeuralVoices.TINY_LIVELINESS), value).apply();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        if (voice.tiny.isDialect()) {
            final View marksCard = findViewById(R.id.card_tiny_marks);
            findViewById(R.id.card_tiny_dialect).setVisibility(View.VISIBLE);
            marksCard.setVisibility(NeuralVoices.readsDialect(this, voice) ? View.VISIBLE : View.GONE);
            CompoundButton dialect = findViewById(R.id.switch_tiny_dialect);
            dialect.setChecked(NeuralVoices.readsDialect(this, voice));
            dialect.setOnCheckedChangeListener((button, checked) -> {
                prefs.edit().putBoolean(NeuralVoices.placeOf(this, voice, NeuralVoices.TINY_DIALECT), checked).apply();
                marksCard.setVisibility(checked ? View.VISIBLE : View.GONE);
            });
            final TextView value = findViewById(R.id.tv_tiny_marks_value);
            value.setText(marksLabel(chosenMarks(voice)));
            marksCard.setOnClickListener(v -> {
                final CharSequence[] labels = {marksLabel(0), marksLabel(1), marksLabel(2)};
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.tiny_marks_title)
                        .setSingleChoiceItems(labels, chosenMarks(voice), (dialog, which) -> {
                            prefs.edit().putString(NeuralVoices.placeOf(this, voice, NeuralVoices.TINY_MARKS), MARKS[which]).apply();
                            value.setText(labels[which]);
                            dialog.dismiss();
                        })
                        .setNegativeButton(R.string.cancel, null)
                        .show();
            });
        }
        if (!voice.tiny.also.isEmpty()) {
            findViewById(R.id.card_tiny_english).setVisibility(View.VISIBLE);
            CompoundButton english = findViewById(R.id.switch_tiny_english);
            english.setChecked(NeuralVoices.readsEnglish(this, voice));
            english.setOnCheckedChangeListener((button, checked) ->
                    prefs.edit().putBoolean(NeuralVoices.placeOf(this, voice, NeuralVoices.TINY_ENGLISH), checked).apply());
        }
    }

    /** "1.5", with "(default)" after the usual one. */
    private String paceLabel(int tenths) {
        String number = String.format(Locale.US, "%d.%d", tenths / 10, tenths % 10);
        return tenths == NeuralVoices.DEFAULT_MAX_PACE ? getString(R.string.rule_default_suffix, number) : number;
    }
}
