package com.memscan.mod;

import android.app.Activity;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

public class InfoActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF101320);
        TextView t = new TextView(this);
        t.setTextColor(0xFFEAF0FF);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setPadding(48, 120, 48, 96);
        t.setText("MemScan Mod\n\n"
                + "This is an Xposed module. It does nothing when opened normally.\n\n"
                + "How to use:\n"
                + "1. Open NPatch and choose the game APK.\n"
                + "2. Pick the embed / integrated modules option and select MemScan Mod.\n"
                + "3. Patch, uninstall the original game, install the patched APK.\n"
                + "4. Open the patched game. A floating M bubble appears. Tap it.\n\n"
                + "Scan: choose a type, enter your coin value, NEW SCAN, change the value in the game, enter the new value, NEXT SCAN. "
                + "Repeat until few results remain, then SAVE, EDIT and FREEZE.\n\n"
                + "Use only on offline or single-player games and apps.");
        sv.addView(t, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(sv);
    }
}
