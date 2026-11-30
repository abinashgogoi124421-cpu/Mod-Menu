package com.memscan.mod;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

final class Panel {
    static final int MP = ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WC = ViewGroup.LayoutParams.WRAP_CONTENT;
    static final int BG = 0xF2101320;
    static final int CARD = 0xFF1A1F30;
    static final int CARD2 = 0xFF262D45;
    static final int ACC = 0xFF00E5C3;
    static final int ACC2 = 0xFF7C5CFF;
    static final int TXT = 0xFFEAF0FF;
    static final int DIM = 0xFF8B94B0;
    static final int RED = 0xFFFF5470;
    static final int ICE = 0xFF2F80FF;
    static final int DARK = 0xFF06121A;
    static final int WHITE = 0xFFFFFFFF;

    static final String[] MODE_LABEL = {"= Exact", "↔ Range", "≠ Changed", "= Same", "▲ Up", "▼ Down", "+ By", "− By"};
    static final String[] GRP_LABEL = {"ANON", "JAVA", "C-DATA", "STACK", "OTHER"};
    static final int[] GRP_BIT = {Engine.G_ANON, Engine.G_JAVA, Engine.G_CDATA, Engine.G_STACK, Engine.G_OTHER};
    static final int[] FREEZE_MS = {10, 30, 100, 250};
    static final int PER = 30;
    static final Handler H = new Handler(Looper.getMainLooper());
    static float dens = 3f;

    // persistent state
    static int selType = Engine.INT;
    static int selMode = Engine.M_EXACT;
    static int groups = Engine.G_ANON | Engine.G_JAVA | Engine.G_CDATA | Engine.G_STACK;
    static boolean ro = false;
    static String lastV1 = "";
    static String lastV2 = "";
    static Engine.Results rs;
    static int page = 0;
    static long hexBase = 0;
    static volatile boolean busy = false;

    static Panel cur;
    static View bubble;
    static Activity bubbleAct;
    static int bx = -1;
    static int by = -1;

    interface OnInput {
        void ok(String text, boolean freeze);
    }

    // ---------------------------------------------------------------- static helpers

    static int dp(float v) {
        return (int) (v * dens + 0.5f);
    }

    static GradientDrawable shape(int fill, float rDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(rDp));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    static void chipStyle(TextView t, boolean on) {
        t.setTextColor(on ? DARK : TXT);
        t.setBackground(shape(on ? ACC : CARD2, 16, 0));
    }

    static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    static LinearLayout.LayoutParams lpm(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(l, t, r, b);
        return p;
    }

    static LinearLayout.LayoutParams lpwm(float weight, int l, int r) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, WC, weight);
        p.setMargins(l, 0, r, 0);
        return p;
    }

    static String sh(int n) {
        return n >= 100000 ? (n / 1000) + "k" : String.valueOf(n);
    }

    // ---------------------------------------------------------------- floating bubble

    static void onResume(Activity a) {
        try {
            dens = a.getResources().getDisplayMetrics().density;
            attachBubble(a);
        } catch (Throwable t) {
            // never crash the host app
        }
    }

    static void onPause(Activity a) {
        try {
            if (cur != null && cur.a == a && cur.d != null) cur.d.dismiss();
            if (bubbleAct == a) detachBubble();
        } catch (Throwable t) {
            // never crash the host app
        }
    }

    static void detachBubble() {
        try {
            if (bubble != null && bubble.getParent() instanceof ViewGroup) {
                ((ViewGroup) bubble.getParent()).removeView(bubble);
            }
        } catch (Throwable t) {
            // ignore
        }
        bubble = null;
        bubbleAct = null;
    }

    static void attachBubble(final Activity a) {
        if (bubbleAct == a && bubble != null && bubble.getParent() != null) return;
        detachBubble();
        if (!(a.getWindow().getDecorView() instanceof ViewGroup)) return;
        final ViewGroup decor = (ViewGroup) a.getWindow().getDecorView();
        final DisplayMetrics dm = a.getResources().getDisplayMetrics();
        final int sz = dp(50);
        final TextView b = new TextView(a);
        b.setText("M");
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(DARK);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{ACC, ACC2});
        g.setShape(GradientDrawable.OVAL);
        g.setStroke(dp(2), 0xAAFFFFFF);
        b.setBackground(g);
        b.setAlpha(0.88f);
        if (bx < 0) {
            bx = dm.widthPixels - sz - dp(6);
            by = dm.heightPixels / 3;
        }
        bx = Math.max(0, Math.min(bx, dm.widthPixels - sz));
        by = Math.max(0, Math.min(by, dm.heightPixels - sz));
        decor.addView(b, new FrameLayout.LayoutParams(sz, sz, Gravity.TOP | Gravity.START));
        b.setX(bx);
        b.setY(by);
        b.setOnTouchListener(new View.OnTouchListener() {
            float offX, offY, startX, startY;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: {
                        offX = e.getRawX() - v.getX();
                        offY = e.getRawY() - v.getY();
                        startX = e.getRawX();
                        startY = e.getRawY();
                        moved = false;
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE: {
                        if (Math.abs(e.getRawX() - startX) > dp(8) || Math.abs(e.getRawY() - startY) > dp(8)) moved = true;
                        if (moved) {
                            float nx = Math.max(0, Math.min(e.getRawX() - offX, dm.widthPixels - sz));
                            float ny = Math.max(0, Math.min(e.getRawY() - offY, dm.heightPixels - sz));
                            v.setX(nx);
                            v.setY(ny);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP: {
                        if (!moved) {
                            open(a);
                        } else {
                            float cx = v.getX() + sz / 2f;
                            float target = cx < dm.widthPixels / 2f ? dp(2) : dm.widthPixels - sz - dp(2);
                            v.animate().x(target).setDuration(150).start();
                            bx = (int) target;
                            by = (int) v.getY();
                        }
                        return true;
                    }
                    default:
                        return true;
                }
            }
        });
        bubble = b;
        bubbleAct = a;
    }

    static void open(Activity a) {
        try {
            if (cur != null && cur.d != null && cur.d.isShowing()) return;
            Panel p = new Panel(a);
            cur = p;
            p.show();
        } catch (Throwable t) {
            cur = null;
            if (bubble != null) bubble.setVisibility(View.VISIBLE);
            try {
                Toast.makeText(a, "MemScan error: " + t, Toast.LENGTH_LONG).show();
            } catch (Throwable t2) {
                // ignore
            }
        }
    }

    // ---------------------------------------------------------------- instance state

    final Activity a;
    Dialog d;
    FrameLayout body;
    final View[] pages = new View[4];
    final TextView[] tabs = new TextView[4];
    final TextView[] typeChips = new TextView[9];
    final TextView[] modeChips = new TextView[8];
    final TextView[] grpChips = new TextView[5];
    int tab = 0;
    boolean alive = true;
    TextView status, hint, btnNew, btnNext, resInfo, hexDecode, roChip;
    EditText etV1, etV2, etAddr;
    LinearLayout resRows, savedRows, hexRows, barBox;
    View barFill, barRest;
    final List<Runnable> live = new ArrayList<Runnable>();

    final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!alive) return;
            if (tab == 1 || tab == 2) {
                for (Runnable r : new ArrayList<Runnable>(live)) {
                    try {
                        r.run();
                    } catch (Throwable t) {
                        // ignore
                    }
                }
            }
            H.postDelayed(this, 700);
        }
    };

    final Runnable pollProgress = new Runnable() {
        @Override
        public void run() {
            if (!busy || !alive) return;
            long tot = Engine.progTotal;
            if (tot > 0) {
                float p = Math.min(1f, Engine.PROG.get() / (float) tot);
                setProgress(p);
                setStatus("Scanning... " + (int) (p * 100) + "%  (tap the scan button again to cancel)");
            }
            H.postDelayed(this, 150);
        }
    };

    Panel(Activity act) {
        a = act;
    }

    // ---------------------------------------------------------------- view helpers

    TextView tv(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    TextView button(String s, int bg, int fg, View.OnClickListener l) {
        TextView t = tv(s, 13, fg, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(10), dp(12), dp(10));
        t.setBackground(shape(bg, 10, 0));
        t.setOnClickListener(l);
        return t;
    }

    TextView mini(String s, int bg, int fg, View.OnClickListener l) {
        TextView t = tv(s, 11, fg, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(9), dp(7), dp(9), dp(7));
        t.setBackground(shape(bg, 8, 0));
        t.setOnClickListener(l);
        return t;
    }

    TextView chip(String s, boolean on) {
        TextView t = tv(s, 12, TXT, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(7), dp(12), dp(7));
        chipStyle(t, on);
        return t;
    }

    TextView label(String s) {
        TextView t = tv(s, 10, DIM, true);
        t.setLetterSpacing(0.12f);
        t.setPadding(0, dp(10), 0, dp(4));
        return t;
    }

    LinearLayout hbox() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    LinearLayout vbox() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    EditText input(String hintText) {
        EditText e = new EditText(a);
        e.setHint(hintText);
        e.setHintTextColor(DIM);
        e.setTextColor(TXT);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setImeOptions(EditorInfo.IME_ACTION_DONE);
        e.setBackground(shape(CARD2, 10, 0));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        return e;
    }

    void toast(String m) {
        try {
            Toast.makeText(a, m == null ? "Error" : m, Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            // ignore
        }
    }

    void setStatus(String s) {
        if (status != null) status.setText(s);
    }

    void setProgress(float p) {
        if (barFill == null) return;
        float q = Math.max(0f, Math.min(1f, p));
        ((LinearLayout.LayoutParams) barFill.getLayoutParams()).weight = q;
        ((LinearLayout.LayoutParams) barRest.getLayoutParams()).weight = 1f - q;
        barBox.requestLayout();
    }

    // ---------------------------------------------------------------- window

    void show() {
        DisplayMetrics dm = a.getResources().getDisplayMetrics();
        dens = dm.density;
        boolean land = dm.widthPixels > dm.heightPixels;
        int w = Math.min((int) (dm.widthPixels * 0.95f), dp(600));
        int h = (int) (dm.heightPixels * (land ? 0.94f : 0.80f));

        LinearLayout root = vbox();
        root.setBackground(shape(BG, 18, 0x6600E5C3));
        root.addView(buildTitle(), lp(MP, WC));
        root.addView(buildTabs(), lpm(MP, WC, dp(10), dp(2), dp(10), dp(4)));
        body = new FrameLayout(a);
        pages[0] = buildScan();
        pages[1] = buildResults();
        pages[2] = buildSaved();
        pages[3] = buildHex();
        for (int i = 0; i < 4; i++) body.addView(pages[i], new FrameLayout.LayoutParams(MP, MP));
        root.addView(body, new LinearLayout.LayoutParams(MP, 0, 1f));
        root.addView(buildFooter(), lp(MP, WC));

        refreshType();
        refreshTabLabels();
        setTab(0);

        d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(root);
        Window win = d.getWindow();
        win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        win.setLayout(w, h);
        win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        win.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
        win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.setCanceledOnTouchOutside(false);
        d.setOnDismissListener(di -> {
            alive = false;
            if (cur == this) cur = null;
            if (bubble != null) bubble.setVisibility(View.VISIBLE);
        });
        if (bubble != null) bubble.setVisibility(View.GONE);
        win.setFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        d.show();
        win.getDecorView().setSystemUiVisibility(a.getWindow().getDecorView().getSystemUiVisibility());
        win.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        H.postDelayed(tick, 700);
    }

    View buildTitle() {
        LinearLayout t = hbox();
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(14), dp(10), dp(10), dp(6));
        LinearLayout col = vbox();
        col.addView(tv("◆ MEMSCAN", 16, ACC, true));
        col.addView(tv(a.getPackageName() + "  ·  pid " + android.os.Process.myPid() + "  ·  drag to move", 10, DIM, false));
        t.addView(col, new LinearLayout.LayoutParams(0, WC, 1f));
        t.addView(button("×", CARD2, TXT, v -> d.dismiss()), lp(WC, WC));
        t.setOnTouchListener(new View.OnTouchListener() {
            float lx, ly;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    lx = e.getRawX();
                    ly = e.getRawY();
                    return true;
                }
                if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    WindowManager.LayoutParams p = d.getWindow().getAttributes();
                    p.x += (int) (e.getRawX() - lx);
                    p.y += (int) (e.getRawY() - ly);
                    lx = e.getRawX();
                    ly = e.getRawY();
                    d.getWindow().setAttributes(p);
                }
                return true;
            }
        });
        return t;
    }

    View buildTabs() {
        LinearLayout r = hbox();
        String[] names = {"SCAN", "RESULTS", "SAVED", "HEX"};
        for (int i = 0; i < 4; i++) {
            final int ti = i;
            TextView t = tv(names[i], 12, TXT, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(9), 0, dp(9));
            t.setOnClickListener(v -> setTab(ti));
            tabs[i] = t;
            r.addView(t, lpwm(1f, 0, dp(4)));
        }
        return r;
    }

    View buildFooter() {
        LinearLayout f = vbox();
        f.setPadding(dp(12), dp(4), dp(12), dp(8));
        barBox = hbox();
        barBox.setWeightSum(1f);
        barBox.setBackground(shape(CARD2, 2, 0));
        barFill = new View(a);
        barFill.setBackground(shape(ACC, 2, 0));
        barRest = new View(a);
        barBox.addView(barFill, new LinearLayout.LayoutParams(0, dp(4), 0f));
        barBox.addView(barRest, new LinearLayout.LayoutParams(0, dp(4), 1f));
        f.addView(barBox, lp(MP, dp(4)));
        status = tv("Ready. Pick a type, enter your value, press NEW SCAN.", 11, DIM, false);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.END);
        f.addView(status, lpm(MP, WC, 0, dp(4), 0, 0));
        return f;
    }

    void setTab(int t) {
        tab = t;
        for (int i = 0; i < 4; i++) {
            pages[i].setVisibility(i == t ? View.VISIBLE : View.GONE);
            tabs[i].setTextColor(i == t ? ACC : DIM);
            tabs[i].setBackground(i == t ? shape(CARD2, 10, 0) : null);
        }
        if (t == 1) renderResults();
        if (t == 2) renderSaved();
        if (t == 3) hexRefresh();
    }

    void refreshTabLabels() {
        tabs[0].setText("SCAN");
        tabs[1].setText("RESULTS" + (rs != null && rs.n > 0 ? " (" + sh(rs.n) + ")" : ""));
        tabs[2].setText("SAVED" + (Engine.SAVED.isEmpty() ? "" : " (" + Engine.SAVED.size() + ")"));
        tabs[3].setText("HEX");
        if (btnNext != null) btnNext.setAlpha(rs != null && rs.n > 0 ? 1f : 0.4f);
    }

    // ---------------------------------------------------------------- SCAN tab

    View buildScan() {
        ScrollView sv = new ScrollView(a);
        LinearLayout c = vbox();
        c.setPadding(dp(12), dp(4), dp(12), dp(12));
        sv.addView(c, new ViewGroup.LayoutParams(MP, WC));

        c.addView(label("VALUE TYPE"));
        c.addView(typeRow());
        hint = tv("", 11, DIM, false);
        c.addView(hint, lpm(MP, WC, 0, dp(4), 0, dp(6)));

        c.addView(label("SEARCH MODE"));
        c.addView(modeRow());
        etV1 = input("Value");
        etV2 = input("Max value");
        etV1.setText(lastV1);
        etV2.setText(lastV2);
        c.addView(etV1, lpm(MP, WC, 0, dp(8), 0, 0));
        c.addView(etV2, lpm(MP, WC, 0, dp(6), 0, 0));

        c.addView(label("MEMORY REGIONS"));
        c.addView(regionRow());

        LinearLayout b = hbox();
        btnNew = button("NEW SCAN", ACC, DARK, v -> doScan(false));
        btnNext = button("NEXT SCAN", ACC2, WHITE, v -> doScan(true));
        TextView clr = button("CLEAR", CARD2, TXT, v -> clearResults());
        b.addView(btnNew, lpwm(1.3f, 0, dp(6)));
        b.addView(btnNext, lpwm(1.3f, 0, dp(6)));
        b.addView(clr, lpwm(0.8f, 0, 0));
        c.addView(b, lpm(MP, WC, 0, dp(14), 0, 0));

        TextView tip = tv("1) NEW SCAN with your current coin/health value.  2) Change it in the game (spend, get hit).  3) NEXT SCAN with the new value. Repeat until a few results remain.  4) SAVE, EDIT or FREEZE it. Floats are common for health, so try F32 if I32 finds nothing.", 11, DIM, false);
        c.addView(tip, lpm(MP, WC, 0, dp(12), 0, 0));
        return sv;
    }

    View typeRow() {
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout r = hbox();
        for (int i = 0; i < 9; i++) {
            final int ti = i;
            TextView ch = chip(Engine.TYPE_TAG[i], false);
            ch.setOnClickListener(v -> {
                selType = ti;
                refreshType();
            });
            typeChips[i] = ch;
            r.addView(ch, lpm(WC, WC, 0, 0, dp(6), 0));
        }
        hs.addView(r);
        return hs;
    }

    View modeRow() {
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout r = hbox();
        for (int i = 0; i < 8; i++) {
            final int mi = i;
            TextView ch = chip(MODE_LABEL[i], false);
            ch.setOnClickListener(v -> {
                if (selType >= Engine.HEX && mi != Engine.M_EXACT) return;
                selMode = mi;
                refreshMode();
            });
            modeChips[i] = ch;
            r.addView(ch, lpm(WC, WC, 0, 0, dp(6), 0));
        }
        hs.addView(r);
        return hs;
    }

    View regionRow() {
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout r = hbox();
        for (int i = 0; i < 5; i++) {
            final int gi = i;
            final TextView ch = chip(GRP_LABEL[i], (groups & GRP_BIT[i]) != 0);
            ch.setOnClickListener(v -> {
                groups ^= GRP_BIT[gi];
                chipStyle(ch, (groups & GRP_BIT[gi]) != 0);
            });
            grpChips[i] = ch;
            r.addView(ch, lpm(WC, WC, 0, 0, dp(6), 0));
        }
        roChip = chip("READ-ONLY", ro);
        roChip.setOnClickListener(v -> {
            ro = !ro;
            chipStyle(roChip, ro);
        });
        r.addView(roChip, lp(WC, WC));
        hs.addView(r);
        return hs;
    }

    void refreshType() {
        for (int i = 0; i < 9; i++) chipStyle(typeChips[i], i == selType);
        hint.setText(Engine.TYPE_HINT[selType]);
        if (selType >= Engine.HEX) selMode = Engine.M_EXACT;
        refreshMode();
    }

    void refreshMode() {
        boolean pat = selType >= Engine.HEX;
        for (int i = 0; i < 8; i++) {
            chipStyle(modeChips[i], i == selMode);
            modeChips[i].setAlpha(pat && i != Engine.M_EXACT ? 0.3f : 1f);
        }
        etV2.setVisibility(selMode == Engine.M_RANGE ? View.VISIBLE : View.GONE);
        etV1.setVisibility(selMode >= Engine.M_CHANGED && selMode <= Engine.M_DOWN ? View.GONE : View.VISIBLE);
        String h1 = "Value to find";
        if (selMode == Engine.M_RANGE) h1 = "Min value";
        if (selMode == Engine.M_UPBY) h1 = "Increased by";
        if (selMode == Engine.M_DOWNBY) h1 = "Decreased by";
        if (pat) h1 = selType == Engine.HEX ? "Hex bytes, e.g. DE AD ?? EF" : "Text to find";
        etV1.setHint(h1);
    }

    void clearResults() {
        if (busy) return;
        rs = null;
        page = 0;
        refreshTabLabels();
        setStatus("Results cleared");
        if (tab == 1) renderResults();
    }

    void setBusyUi(boolean b) {
        btnNew.setText(b ? "CANCEL" : "NEW SCAN");
        btnNext.setText(b ? "CANCEL" : "NEXT SCAN");
        if (!b) {
            setProgress(0f);
            refreshTabLabels();
        }
    }

    void doScan(final boolean next) {
        if (busy) {
            Engine.cancel = true;
            setStatus("Cancelling...");
            return;
        }
        lastV1 = etV1.getText().toString();
        lastV2 = etV2.getText().toString();
        Engine.Q q0 = null;
        try {
            q0 = Engine.parse(selType, selMode, lastV1, lastV2);
        } catch (Exception ex) {
            toast(ex.getMessage());
            return;
        }
        final Engine.Q q = q0;
        if (!next && selMode > Engine.M_RANGE) {
            toast("NEW SCAN needs = Exact or Range. Use NEXT SCAN for the other modes.");
            return;
        }
        if (next && (rs == null || rs.n == 0)) {
            toast("Nothing to refine yet. Run NEW SCAN first.");
            return;
        }
        final Engine.Results base = rs;
        final int grp = groups;
        final boolean rdOnly = ro;
        busy = true;
        Engine.cancel = false;
        Engine.progReset(0);
        setBusyUi(true);
        setStatus("Scanning...");
        new Thread(() -> {
            Engine.Results res = null;
            String err = null;
            try {
                res = next ? Engine.nextScan(base, q) : Engine.firstScan(q, grp, rdOnly);
            } catch (Throwable th) {
                err = th.getMessage() == null ? th.toString() : th.getMessage();
            }
            final Engine.Results fr = res;
            final String fe = err;
            final boolean was = Engine.cancel;
            H.post(() -> finishScan(fr, fe, was));
        }, "memscan-scan").start();
        H.postDelayed(pollProgress, 120);
    }

    void finishScan(Engine.Results res, String err, boolean cancelled) {
        busy = false;
        setBusyUi(false);
        if (err != null) {
            setStatus("Error: " + err);
            toast(err);
            return;
        }
        if (cancelled || res == null) {
            setStatus("Scan cancelled");
            return;
        }
        rs = res;
        page = 0;
        refreshTabLabels();
        String s = res.n + (res.n == 1 ? " result" : " results");
        if (res.capped) s += " (capped at " + Engine.MAX_RESULTS + ", use a more specific value or fewer regions)";
        setStatus(s);
        if (res.n > 0) setTab(1);
        else toast("No matches. Try another type (F32/I64), more regions, or check the value.");
    }

    // ---------------------------------------------------------------- RESULTS tab

    View buildResults() {
        LinearLayout c = vbox();
        c.setPadding(dp(10), dp(4), dp(10), dp(6));
        resInfo = tv("", 11, DIM, false);
        c.addView(resInfo, lpm(MP, WC, dp(2), 0, 0, dp(4)));
        LinearLayout nav = hbox();
        nav.addView(button("<", CARD2, TXT, v -> {
            page--;
            renderResults();
        }), lpwm(0.5f, 0, dp(5)));
        nav.addView(button(">", CARD2, TXT, v -> {
            page++;
            renderResults();
        }), lpwm(0.5f, 0, dp(5)));
        nav.addView(button("ALL > SAVED", CARD2, ACC, v -> saveAllResults()), lpwm(1.2f, 0, dp(5)));
        nav.addView(button("SET ALL", ACC2, WHITE, v -> setAllResults()), lpwm(1f, 0, 0));
        c.addView(nav, lpm(MP, WC, 0, 0, 0, dp(6)));
        ScrollView sv = new ScrollView(a);
        resRows = vbox();
        sv.addView(resRows, new ViewGroup.LayoutParams(MP, WC));
        c.addView(sv, new LinearLayout.LayoutParams(MP, 0, 1f));
        return c;
    }

    void renderResults() {
        live.clear();
        resRows.removeAllViews();
        if (rs == null || rs.n == 0) {
            resInfo.setText("No results. Go to SCAN and press NEW SCAN.");
            return;
        }
        int pages2 = (rs.n + PER - 1) / PER;
        if (page >= pages2) page = pages2 - 1;
        if (page < 0) page = 0;
        int from = page * PER;
        int to = Math.min(rs.n, from + PER);
        resInfo.setText(rs.n + " results  |  " + (from + 1) + "-" + to + "  |  page " + (page + 1) + "/" + pages2 + "  |  " + Engine.TYPE_TAG[rs.type]);
        for (int i = from; i < to; i++) resRows.addView(resRow(i), lpm(MP, WC, 0, 0, 0, dp(6)));
    }

    View resRow(int i) {
        final long addr = rs.a[i];
        final int type = rs.type;
        final int len = rs.len;
        LinearLayout r = hbox();
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setBackground(shape(CARD, 10, 0));
        r.setPadding(dp(10), dp(8), dp(8), dp(8));
        LinearLayout left = vbox();
        TextView ad = tv(Engine.hex(addr), 12, ACC, true);
        ad.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        final TextView val = tv(Engine.fmtAt(addr, type, len), 16, TXT, true);
        left.addView(ad);
        left.addView(val);
        r.addView(left, new LinearLayout.LayoutParams(0, WC, 1f));
        r.addView(mini("SAVE", CARD2, ACC, v -> {
            Engine.addSaved(addr, type, len);
            refreshTabLabels();
            toast("Added to SAVED");
        }), lpm(WC, WC, 0, 0, dp(5), 0));
        r.addView(mini("EDIT", CARD2, TXT, v -> prompt("Edit value", Engine.hex(addr), Engine.fmtAt(addr, type, len), true, false,
                (txt, fz) -> applyEdit(addr, type, txt, fz))), lpm(WC, WC, 0, 0, dp(5), 0));
        r.addView(mini("HEX", CARD2, TXT, v -> openHex(addr)), lp(WC, WC));
        live.add(() -> val.setText(Engine.fmtAt(addr, type, len)));
        return r;
    }

    void applyEdit(long addr, int type, String text, boolean freeze) {
        try {
            byte[] b = Engine.enc(type, text);
            if (!Engine.writeAt(addr, b)) {
                toast("Write failed (not writable or memory moved)");
                return;
            }
            if (freeze) {
                Engine.Item it = Engine.addSaved(addr, type, b.length);
                it.len = b.length;
                it.fz = b;
                it.frozen = true;
                Engine.ensureFreezer();
                refreshTabLabels();
            }
            toast(freeze ? "Written and frozen" : "Written");
        } catch (Exception ex) {
            toast(ex.getMessage());
        }
    }

    void saveAllResults() {
        if (rs == null || rs.n == 0) return;
        int n = Math.min(rs.n, 500);
        for (int i = 0; i < n; i++) Engine.addSaved(rs.a[i], rs.type, rs.len);
        refreshTabLabels();
        toast(n + " added to SAVED" + (rs.n > n ? " (first 500)" : ""));
    }

    void setAllResults() {
        if (rs == null || rs.n == 0) return;
        final Engine.Results r = rs;
        prompt("Set ALL " + r.n + " results", "Writes one value to every result", "", true, false, (txt, fz) -> {
            final byte[] b;
            try {
                b = Engine.enc(r.type, txt);
            } catch (Exception ex) {
                toast(ex.getMessage());
                return;
            }
            setStatus("Writing " + r.n + " addresses...");
            new Thread(() -> {
                int ok = 0;
                for (int i = 0; i < r.n; i++) {
                    if (Engine.writeAt(r.a[i], b)) ok++;
                    if (fz && i < 500) {
                        Engine.Item it = Engine.addSaved(r.a[i], r.type, b.length);
                        it.len = b.length;
                        it.fz = b;
                        it.frozen = true;
                    }
                }
                if (fz) Engine.ensureFreezer();
                final int done = ok;
                H.post(() -> {
                    refreshTabLabels();
                    setStatus("Wrote " + done + " of " + r.n + " addresses");
                    toast("Wrote " + done + " of " + r.n);
                });
            }, "memscan-setall").start();
        });
    }

    // ---------------------------------------------------------------- SAVED tab

    View buildSaved() {
        LinearLayout c = vbox();
        c.setPadding(dp(10), dp(4), dp(10), dp(6));
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout bar = hbox();
        bar.addView(button("FREEZE ALL", ICE, WHITE, v -> freezeAll(true)), lpm(WC, WC, 0, 0, dp(5), 0));
        bar.addView(button("UNFREEZE", CARD2, TXT, v -> freezeAll(false)), lpm(WC, WC, 0, 0, dp(5), 0));
        bar.addView(button("REMOVE ALL", CARD2, RED, v -> {
            freezeAll(false);
            Engine.SAVED.clear();
            refreshTabLabels();
            renderSaved();
        }), lpm(WC, WC, 0, 0, dp(5), 0));
        final TextView iv = chip(Engine.freezeMs + " ms", false);
        iv.setOnClickListener(v -> {
            int ix = 0;
            for (int kk = 0; kk < FREEZE_MS.length; kk++) {
                if (FREEZE_MS[kk] == Engine.freezeMs) ix = kk;
            }
            Engine.freezeMs = FREEZE_MS[(ix + 1) % FREEZE_MS.length];
            iv.setText(Engine.freezeMs + " ms");
        });
        bar.addView(iv, lp(WC, WC));
        hs.addView(bar);
        c.addView(hs, lpm(MP, WC, 0, 0, 0, dp(6)));
        ScrollView sv = new ScrollView(a);
        savedRows = vbox();
        sv.addView(savedRows, new ViewGroup.LayoutParams(MP, WC));
        c.addView(sv, new LinearLayout.LayoutParams(MP, 0, 1f));
        return c;
    }

    void renderSaved() {
        live.clear();
        savedRows.removeAllViews();
        if (Engine.SAVED.isEmpty()) {
            savedRows.addView(tv("Saved list is empty. Press SAVE on a result.", 12, DIM, false));
            return;
        }
        for (Engine.Item it : Engine.SAVED) savedRows.addView(savedRow(it), lpm(MP, WC, 0, 0, 0, dp(6)));
    }

    View savedRow(final Engine.Item it) {
        LinearLayout r = vbox();
        r.setBackground(shape(CARD, 10, 0));
        r.setPadding(dp(10), dp(8), dp(8), dp(8));
        LinearLayout top = hbox();
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView ad = tv(Engine.hex(it.addr), 12, ACC, true);
        ad.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        top.addView(ad, new LinearLayout.LayoutParams(0, WC, 1f));
        TextView ty = mini(Engine.TYPE_TAG[it.type], CARD2, TXT, null);
        ty.setOnClickListener(v -> {
            if (it.type < Engine.HEX) {
                it.type = Engine.nextNumType(it.type);
                it.len = Engine.size(it.type);
                it.frozen = false;
                renderSaved();
            }
        });
        top.addView(ty, lpm(WC, WC, 0, 0, dp(6), 0));
        top.addView(mini("×", CARD2, RED, v -> {
            it.frozen = false;
            Engine.SAVED.remove(it);
            refreshTabLabels();
            renderSaved();
        }), lp(WC, WC));
        r.addView(top);

        LinearLayout bot = hbox();
        bot.setGravity(Gravity.CENTER_VERTICAL);
        final TextView val = tv(Engine.fmtAt(it.addr, it.type, it.len), 16, TXT, true);
        bot.addView(val, new LinearLayout.LayoutParams(0, WC, 1f));
        bot.addView(mini("EDIT", CARD2, ACC, v -> prompt("Edit value", Engine.hex(it.addr), Engine.fmtAt(it.addr, it.type, it.len), true, it.frozen,
                (txt, fz) -> savedEdit(it, txt, fz))), lpm(WC, WC, 0, 0, dp(5), 0));
        final TextView fzb = mini("", CARD2, TXT, null);
        styleFreeze(fzb, it.frozen);
        fzb.setOnClickListener(v -> toggleFreeze(it, fzb));
        bot.addView(fzb, lpm(WC, WC, 0, 0, dp(5), 0));
        bot.addView(mini("HEX", CARD2, TXT, v -> openHex(it.addr)), lp(WC, WC));
        r.addView(bot, lpm(MP, WC, 0, dp(4), 0, 0));
        live.add(() -> val.setText(Engine.fmtAt(it.addr, it.type, it.len)));
        return r;
    }

    void styleFreeze(TextView b, boolean on) {
        b.setText(on ? "FROZEN" : "FREEZE");
        b.setTextColor(on ? WHITE : TXT);
        b.setBackground(shape(on ? ICE : CARD2, 8, 0));
    }

    void toggleFreeze(Engine.Item it, TextView btn) {
        if (it.frozen) {
            it.frozen = false;
        } else {
            byte[] cur = new byte[it.len];
            if (Engine.readAt(it.addr, cur, it.len) != it.len) {
                toast("Cannot read this address");
                return;
            }
            it.fz = cur;
            it.frozen = true;
            Engine.ensureFreezer();
        }
        styleFreeze(btn, it.frozen);
    }

    void savedEdit(Engine.Item it, String text, boolean freeze) {
        try {
            byte[] b = Engine.enc(it.type, text);
            if (!Engine.writeAt(it.addr, b)) {
                toast("Write failed (not writable or memory moved)");
                return;
            }
            it.len = b.length;
            if (freeze) {
                it.fz = b;
                it.frozen = true;
                Engine.ensureFreezer();
            } else {
                it.frozen = false;
            }
            renderSaved();
        } catch (Exception ex) {
            toast(ex.getMessage());
        }
    }

    void freezeAll(boolean on) {
        for (Engine.Item it : Engine.SAVED) {
            if (on) {
                byte[] cur = new byte[it.len];
                if (Engine.readAt(it.addr, cur, it.len) == it.len) {
                    it.fz = cur;
                    it.frozen = true;
                }
            } else {
                it.frozen = false;
            }
        }
        if (on) Engine.ensureFreezer();
        renderSaved();
    }

    // ---------------------------------------------------------------- HEX tab

    View buildHex() {
        LinearLayout c = vbox();
        c.setPadding(dp(10), dp(4), dp(10), dp(6));
        LinearLayout bar = hbox();
        etAddr = input("Address (hex), e.g. 7F12345678");
        bar.addView(etAddr, new LinearLayout.LayoutParams(0, WC, 1f));
        bar.addView(button("GO", ACC, DARK, v -> hexGo()), lpm(WC, WC, dp(5), 0, 0, 0));
        bar.addView(button("<", CARD2, TXT, v -> hexMove(-160)), lpm(WC, WC, dp(5), 0, 0, 0));
        bar.addView(button(">", CARD2, TXT, v -> hexMove(160)), lpm(WC, WC, dp(5), 0, 0, 0));
        c.addView(bar, lpm(MP, WC, 0, 0, 0, dp(6)));
        hexDecode = tv("", 11, DIM, false);
        hexDecode.setTypeface(Typeface.MONOSPACE);
        c.addView(hexDecode, lpm(MP, WC, dp(2), 0, 0, dp(6)));
        ScrollView sv = new ScrollView(a);
        hexRows = vbox();
        sv.addView(hexRows, new ViewGroup.LayoutParams(MP, WC));
        c.addView(sv, new LinearLayout.LayoutParams(MP, 0, 1f));
        return c;
    }

    void hexGo() {
        try {
            hexBase = Engine.parseAddr(etAddr.getText().toString()) & ~7L;
        } catch (Exception ex) {
            toast(ex.getMessage());
            return;
        }
        hexRefresh();
    }

    void hexMove(int delta) {
        if (hexBase == 0) return;
        hexBase = Math.max(0, hexBase + delta);
        etAddr.setText(Engine.hex(hexBase));
        hexRefresh();
    }

    void openHex(long addr) {
        hexBase = addr & ~7L;
        etAddr.setText(Engine.hex(hexBase));
        setTab(3);
    }

    void hexRefresh() {
        hexRows.removeAllViews();
        if (hexBase == 0) {
            hexDecode.setText("");
            hexRows.addView(tv("Type an address (hex) and press GO, or tap HEX on a result or saved item. Tap a row to edit its bytes.", 12, DIM, false));
            return;
        }
        byte[] d8 = new byte[8];
        if (Engine.readAt(hexBase, d8, 8) == 8) {
            hexDecode.setText("I32 " + Engine.fmt(Engine.INT, d8, 4) + "   F32 " + Engine.fmt(Engine.FLOAT, d8, 4)
                    + "\nI64 " + Engine.fmt(Engine.LONG, d8, 8) + "   F64 " + Engine.fmt(Engine.DOUBLE, d8, 8));
        } else {
            hexDecode.setText("Address not readable");
        }
        for (int row = 0; row < 20; row++) {
            final long ad = hexBase + row * 8L;
            final byte[] b = new byte[8];
            final boolean ok = Engine.readAt(ad, b, 8) == 8;
            StringBuilder sb = new StringBuilder();
            sb.append(Engine.hex(ad)).append("  ");
            if (ok) {
                sb.append(Engine.hexBytes(b, 0, 8)).append("  ");
                for (int i = 0; i < 8; i++) {
                    int ch = b[i] & 0xFF;
                    sb.append(ch >= 32 && ch < 127 ? (char) ch : '.');
                }
            } else {
                sb.append("?? ?? ?? ?? ?? ?? ?? ??");
            }
            TextView t = tv(sb.toString(), 12, ok ? TXT : DIM, false);
            t.setTypeface(Typeface.MONOSPACE);
            t.setPadding(dp(8), dp(5), dp(8), dp(5));
            t.setBackground(shape(row % 2 == 0 ? CARD : 0x00000000, 6, 0));
            if (ok) {
                t.setOnClickListener(v -> prompt("Edit 8 bytes @ " + Engine.hex(ad), "Hex bytes", Engine.hexBytes(b, 0, 8), false, false,
                        (txt, fz) -> hexWrite(ad, txt)));
            }
            hexRows.addView(t, lpm(MP, WC, 0, 0, 0, dp(2)));
        }
    }

    void hexWrite(long ad, String text) {
        try {
            byte[] b = Engine.enc(Engine.HEX, text);
            if (!Engine.writeAt(ad, b)) toast("Write failed");
            hexRefresh();
        } catch (Exception ex) {
            toast(ex.getMessage());
        }
    }

    // ---------------------------------------------------------------- prompt dialog

    void prompt(String title, String sub, String initial, boolean showFreeze, boolean initFreeze, final OnInput cb) {
        final Dialog p = new Dialog(a);
        p.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = vbox();
        box.setPadding(dp(16), dp(14), dp(16), dp(14));
        box.setBackground(shape(0xFF171B2A, 16, 0x6600E5C3));
        box.addView(tv(title, 16, TXT, true));
        TextView sb = tv(sub, 11, ACC, false);
        sb.setTypeface(Typeface.MONOSPACE);
        box.addView(sb, lpm(MP, WC, 0, dp(2), 0, dp(10)));
        final EditText et = input("value");
        et.setText(initial);
        et.setSelectAllOnFocus(true);
        box.addView(et, lp(MP, WC));
        final boolean[] fz = {initFreeze};
        if (showFreeze) {
            final TextView fzChip = chip("FREEZE this value", fz[0]);
            fzChip.setOnClickListener(v -> {
                fz[0] = !fz[0];
                chipStyle(fzChip, fz[0]);
            });
            box.addView(fzChip, lpm(WC, WC, 0, dp(10), 0, 0));
        }
        LinearLayout row = hbox();
        row.addView(button("CANCEL", CARD2, TXT, v -> p.dismiss()), lpwm(1f, 0, dp(8)));
        row.addView(button("APPLY", ACC, DARK, v -> {
            String t = et.getText().toString();
            p.dismiss();
            cb.ok(t, fz[0]);
        }), lpwm(1f, 0, 0));
        box.addView(row, lpm(MP, WC, 0, dp(14), 0, 0));
        et.setOnEditorActionListener((tvw, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                String t = et.getText().toString();
                p.dismiss();
                cb.ok(t, fz[0]);
                return true;
            }
            return false;
        });
        p.setContentView(box);
        Window w = p.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        int pw = Math.min((int) (a.getResources().getDisplayMetrics().widthPixels * 0.9f), dp(420));
        w.setLayout(pw, WC);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        p.show();
    }
}
