package de.marcely.fytplusplus.dudusettings;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/** Opens the settings of the DUDU launcher, or FYT's own on a unit without DUDU, and goes away. */
public class OpenSettingsActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // The screen DUDU's launcher itself opens; its older settings activities redirect to it.
        Intent dudu = new Intent().setClassName(
                "com.dudu.autoui", "com.dudu.autoui.ui.activity.nnset.NNSetActivity");
        Intent fyt = new Intent("com.syu.settings").setPackage("com.syu.settings");
        if (!open(dudu) && !open(fyt)) {
            Toast.makeText(this, R.string.not_found, Toast.LENGTH_LONG).show();
        }
        finish();
    }

    private boolean open(Intent intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }
}
