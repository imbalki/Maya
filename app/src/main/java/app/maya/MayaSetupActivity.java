package app.maya;

import android.content.Intent;
import android.os.Bundle;

/** Keeps Buddy's full settings available after setup; unfinished setup opens Maya's new guide. */
public class MayaSetupActivity extends SetupActivity {
    @Override protected void onCreate(Bundle state) {
        if (!Prefs.onboarded(this) && getIntent().getStringExtra("page") == null) {
            super.onCreate(state);
            startActivity(new Intent(this, MayaFirstRunActivity.class));
            finish();
            return;
        }
        super.onCreate(state);
    }
}
