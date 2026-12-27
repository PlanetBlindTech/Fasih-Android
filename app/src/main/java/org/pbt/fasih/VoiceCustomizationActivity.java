package org.pbt.fasih;

import android.os.Bundle;
import android.view.View;
import com.google.android.material.appbar.MaterialToolbar;
import androidx.appcompat.app.AppCompatActivity;

/** Which voice reads the numbers, the emojis, the signs, and the letters that neither the main voice nor the secondary one reads. */
public class VoiceCustomizationActivity extends AppCompatActivity {
    @Override
    public void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        setContentView(R.layout.activity_voice_customization);
        MaterialToolbar materialToolbar = (MaterialToolbar) findViewById(R.id.settings_toolbar);
        if (materialToolbar != null) {
            setSupportActionBar(materialToolbar);
            materialToolbar.setNavigationOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    VoiceCustomizationActivity.this.onBackPressed();
                }
            });
        }
        VoiceCustomizationHelper.setupVoiceCards(this);
    }

    @Override
    public void onResume() {
        super.onResume();
        // The voices that come with Fasih, while they are still being put in place on the first start.
        AssetExtractor.whenReady(this, () -> VoiceCustomizationHelper.updateVoiceCards(this));
        VoiceCustomizationHelper.updateVoiceCards(this);
    }
}
