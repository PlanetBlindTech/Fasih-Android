package org.pbt.fasih;

import android.content.Context;
import android.widget.FrameLayout;

import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

/** A text box that carries its own name, as those of the layouts do: one item for a screen reader, not a name and then a box. */
final class NamedField {
    /** What a dialog shows: the box with its margins. */
    final FrameLayout view;
    final TextInputEditText input;

    NamedField(Context context, String name) {
        view = new FrameLayout(context);
        int pad = (int) (20 * context.getResources().getDisplayMetrics().density);
        view.setPadding(pad, pad, pad, 0);
        TextInputLayout box = new TextInputLayout(context, null, com.google.android.material.R.attr.textInputOutlinedStyle);
        box.setHint(name);
        input = new TextInputEditText(box.getContext());
        box.addView(input, new android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        view.addView(box);
    }
}
