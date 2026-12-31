package org.pbt.fasih;

import android.content.Context;
import android.os.Bundle;
import android.widget.EditText;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * A text box's long text (a whole book pasted) while its screen is made again. Android keeps the text itself, but
 * closes the app when the saved state comes near 1 MB: a long text goes into a file of the cache instead.
 */
final class LongTextState {
    /** Characters up to which Android keeps the text itself. */
    static final int LIMIT = 50000;
    private static final String KEY = "long_text_";

    private LongTextState() {
    }

    private static File file(Context context, String name) {
        return new File(context.getCacheDir(), "long_text_" + name + ".txt");
    }

    /** Call before super.onSaveInstanceState. */
    static void save(Context context, EditText box, String name, Bundle out) {
        if (box == null || out == null) {
            return;
        }
        CharSequence text = box.getText();
        boolean isLong = text != null && text.length() > LIMIT;
        box.setSaveEnabled(!isLong);
        if (!isLong) {
            return;
        }
        try (FileOutputStream file = new FileOutputStream(file(context, name))) {
            file.write(text.toString().getBytes(StandardCharsets.UTF_8));
            out.putInt(KEY + name, Math.max(0, box.getSelectionStart()));
        } catch (Throwable t) {
            android.util.Log.w("Fasih.LongTextState", "The text was not kept", t);
            // no room: the text is lost with the screen, the app is not
        }
    }

    /** Call at the end of onCreate. */
    static void restore(Context context, EditText box, String name, Bundle saved) {
        if (box == null || saved == null || !saved.containsKey(KEY + name)) {
            return;
        }
        File file = file(context, name);
        try (FileInputStream in = new FileInputStream(file)) {
            String text = DictionaryManager.readUtf8(in);
            box.setText(text);
            box.setSelection(Math.min(saved.getInt(KEY + name), box.length()));
        } catch (Throwable t) {
            android.util.Log.w("Fasih.LongTextState", "The kept text could not be read", t);
        }
    }
}
