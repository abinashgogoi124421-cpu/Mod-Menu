package com.memscan.mod;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

final class Engine {
    static final int BYTE = 0, SHORT = 1, INT = 2, LONG = 3, FLOAT = 4, DOUBLE = 5, HEX = 6, UTF8 = 7, UTF16 = 8;
    static final String[] TYPE_TAG = {"I8", "I16", "I32", "I64", "F32", "F64", "HEX", "TXT8", "TXT16"};
    static final String[] TYPE_HINT = {
            "Byte, 1 byte (-128..255). Example: 100",
            "Short, 2 bytes. Example: 5000",
            "Int / DWORD, 4 bytes. Decimal or 0x hex. Example: 1500 or 0x5DC",
            "Long / QWORD, 8 bytes. Decimal or 0x hex",
            "Float, 4 bytes. Example: 99.5",
            "Double, 8 bytes. Example: 99.5",
            "Hex bytes, ?? = any byte. Example: DE AD ?? EF",
            "Text UTF-8, any language. Example: Gold",
            "Text UTF-16, any language (Java / Unity strings). Example: Gold"};

    static final int M_EXACT = 0, M_RANGE = 1, M_CHANGED = 2, M_SAME = 3, M_UP = 4, M_DOWN = 5, M_UPBY = 6, M_DOWNBY = 7;
    static final int G_ANON = 1, G_JAVA = 2, G_CDATA = 4, G_STACK = 8, G_OTHER = 16;
    static final int MAX_RESULTS = 2000000;
    static final int SLICE = 1 << 20;
    static final int PAT_MAX = 4096;
    static final int BLOCK = 65536;

    static volatile boolean cancel = false;
    static final AtomicLong PROG = new AtomicLong();
    static volatile long progTotal = 0;
    static String openError = "";
    static boolean canWrite = true;
    static volatile int freezeMs = 30;

    private static RandomAccessFile shared;
    private static Thread freezer;
    private static final ThreadLocal<byte[]> TL = new ThreadLocal<byte[]>();
    private static final char[] HX = "0123456789ABCDEF".toCharArray();

    static final CopyOnWriteArrayList<Item> SAVED = new CopyOnWriteArrayList<Item>();

    static final class Region {
        long s;
        long e;
    }

    static final class Hits {
        long[] a = new long[0];
        long[] v = new long[0];
        int n;

        void add(long ad, long val) {
            if (n == a.length) {
                int nl = Math.max(64, n * 2);
                a = Arrays.copyOf(a, nl);
                v = Arrays.copyOf(v, nl);
            }
            a[n] = ad;
            v[n] = val;
            n++;
        }
    }

    static final class Results {
        long[] a = new long[0];
        long[] v = new long[0];
        int n;
        int type;
        int len;
        boolean capped;
    }

    static final class Q {
        int type, mode, size;
        boolean isF;
        long raw, l1, l2;
        double d1, d2;
        byte[] pat, mask;
    }

    static final class Item {
        long addr;
        int type;
        int len;
        volatile boolean frozen;
        volatile byte[] fz;
    }

    // ---------------------------------------------------------------- low level memory access

    private static RandomAccessFile shared() {
        if (shared == null) {
            try {
                shared = new RandomAccessFile("/proc/self/mem", "rw");
                canWrite = true;
            } catch (Throwable t) {
                try {
                    shared = new RandomAccessFile("/proc/self/mem", "r");
                    canWrite = false;
                } catch (Throwable t2) {
                    openError = String.valueOf(t2);
                    shared = null;
                }
            }
        }
        return shared;
    }

    static synchronized boolean open() {
        return shared() != null;
    }

    static int readFull(RandomAccessFile f, long addr, byte[] buf, int len) {
        int got = 0;
        try {
            f.seek(addr);
            while (got < len) {
                int r = f.read(buf, got, len - got);
                if (r <= 0) break;
                got += r;
            }
        } catch (Throwable t) {
            // unreadable, return what we got
        }
        return got;
    }

    static synchronized int readAt(long addr, byte[] buf, int len) {
        RandomAccessFile f = shared();
        if (f == null) return 0;
        return readFull(f, addr, buf, len);
    }

    static synchronized boolean writeAt(long addr, byte[] data) {
        RandomAccessFile f = shared();
        if (f == null || !canWrite) return false;
        try {
            f.seek(addr);
            f.write(data, 0, data.length);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void closeQuiet(RandomAccessFile f) {
        if (f != null) {
            try {
                f.close();
            } catch (Throwable t) {
                // ignore
            }
        }
    }

    // ---------------------------------------------------------------- number helpers

    static int size(int type) {
        switch (type) {
            case BYTE:
                return 1;
            case SHORT:
                return 2;
            case INT:
            case FLOAT:
                return 4;
            default:
                return 8;
        }
    }

    static long msk(int size) {
        return size >= 8 ? -1L : ((1L << (size * 8)) - 1L);
    }

    static long sx(long raw, int size) {
        if (size == 1) return (byte) raw;
        if (size == 2) return (short) raw;
        if (size == 4) return (int) raw;
        return raw;
    }

    static long rd(byte[] b, int o, int sz) {
        switch (sz) {
            case 1:
                return b[o] & 0xFFL;
            case 2:
                return (b[o] & 0xFFL) | ((b[o + 1] & 0xFFL) << 8);
            case 4:
                return (b[o] & 0xFFL) | ((b[o + 1] & 0xFFL) << 8) | ((b[o + 2] & 0xFFL) << 16) | ((b[o + 3] & 0xFFL) << 24);
            default:
                long v = 0;
                for (int k = 7; k >= 0; k--) v = (v << 8) | (b[o + k] & 0xFFL);
                return v;
        }
    }

    static double toD(long raw, int type) {
        if (type == FLOAT) return (double) Float.intBitsToFloat((int) raw);
        if (type == DOUBLE) return Double.longBitsToDouble(raw);
        return (double) sx(raw, size(type));
    }

    static int nextNumType(int t) {
        switch (t) {
            case INT:
                return FLOAT;
            case FLOAT:
                return LONG;
            case LONG:
                return DOUBLE;
            case DOUBLE:
                return BYTE;
            case BYTE:
                return SHORT;
            default:
                return INT;
        }
    }

    static long parseL(String s, int size) throws Exception {
        String t = s == null ? "" : s.trim();
        if (t.length() == 0) throw new Exception("Enter a value");
        try {
            if (t.startsWith("0x") || t.startsWith("0X")) {
                java.math.BigInteger bi = new java.math.BigInteger(t.substring(2), 16);
                if (bi.bitLength() > size * 8) throw new Exception("Hex value too big for this type");
                return bi.longValue();
            }
            long dv = Long.parseLong(t.startsWith("+") ? t.substring(1) : t);
            if (size < 8) {
                long lo = -(1L << (size * 8 - 1));
                long hi = (1L << (size * 8)) - 1L;
                if (dv < lo || dv > hi) throw new Exception("Value out of range for this type");
            }
            return dv;
        } catch (NumberFormatException nf) {
            throw new Exception("Not a valid number: " + t);
        }
    }

    static double parseD(String s) throws Exception {
        String t = s == null ? "" : s.trim().replace(',', '.');
        if (t.length() == 0) throw new Exception("Enter a value");
        try {
            return Double.parseDouble(t);
        } catch (NumberFormatException nf) {
            throw new Exception("Not a valid number: " + t);
        }
    }

    static long parseAddr(String s) throws Exception {
        String t = s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
        if (t.startsWith("0x")) t = t.substring(2);
        if (t.length() == 0) throw new Exception("Enter an address in hex");
        try {
            long v = Long.parseLong(t, 16);
            if (v < 0) throw new Exception("Bad address");
            return v;
        } catch (NumberFormatException nf) {
            throw new Exception("Bad hex address");
        }
    }

    static String hex(long v) {
        return Long.toHexString(v).toUpperCase(Locale.US);
    }

    static String hexBytes(byte[] b, int off, int len) {
        StringBuilder sb = new StringBuilder(len * 3);
        for (int i = 0; i < len; i++) {
            if (i > 0) sb.append(' ');
            int x = b[off + i] & 0xFF;
            sb.append(HX[x >> 4]).append(HX[x & 15]);
        }
        return sb.toString();
    }

    static void parseHex(String s, Q q) throws Exception {
        String t = s == null ? "" : s.replaceAll("[\\s,]", "").replace("0x", "").replace("0X", "");
        if (t.length() == 0 || (t.length() & 1) != 0) throw new Exception("Hex needs full bytes, e.g. DE AD ?? EF");
        int n = t.length() / 2;
        if (n > PAT_MAX) throw new Exception("Pattern too long");
        q.pat = new byte[n];
        q.mask = new byte[n];
        boolean any = false;
        for (int i = 0; i < n; i++) {
            char c1 = t.charAt(2 * i);
            char c2 = t.charAt(2 * i + 1);
            if ((c1 == '?' || c1 == '*') && (c2 == '?' || c2 == '*')) {
                q.pat[i] = 0;
                q.mask[i] = 0;
            } else {
                int h = Character.digit(c1, 16);
                int l = Character.digit(c2, 16);
                if (h < 0 || l < 0) throw new Exception("Bad hex: " + c1 + c2);
                q.pat[i] = (byte) (h * 16 + l);
                q.mask[i] = (byte) 0xFF;
                any = true;
            }
        }
        if (!any) throw new Exception("Pattern is all wildcards");
    }

    static Q parse(int type, int mode, String s1, String s2) throws Exception {
        Q q = new Q();
        q.type = type;
        q.mode = mode;
        if (type >= HEX) {
            q.mode = M_EXACT;
            if (type == HEX) {
                parseHex(s1, q);
            } else {
                if (s1 == null || s1.length() == 0) throw new Exception("Enter the text to search");
                q.pat = s1.getBytes(type == UTF8 ? "UTF-8" : "UTF-16LE");
                if (q.pat.length > PAT_MAX) throw new Exception("Text too long");
                q.mask = new byte[q.pat.length];
                Arrays.fill(q.mask, (byte) 0xFF);
            }
            q.size = q.pat.length;
            return q;
        }
        q.size = size(type);
        q.isF = type == FLOAT || type == DOUBLE;
        if (mode == M_EXACT) {
            if (q.isF) {
                q.d1 = parseD(s1);
                q.raw = type == FLOAT ? (Float.floatToIntBits((float) q.d1) & 0xFFFFFFFFL) : Double.doubleToLongBits(q.d1);
            } else {
                q.l1 = parseL(s1, q.size);
                q.raw = q.l1 & msk(q.size);
            }
        } else if (mode == M_RANGE) {
            if (q.isF) {
                q.d1 = parseD(s1);
                q.d2 = parseD(s2);
                if (q.d1 > q.d2) {
                    double tmp = q.d1;
                    q.d1 = q.d2;
                    q.d2 = tmp;
                }
            } else {
                q.l1 = sx(parseL(s1, q.size) & msk(q.size), q.size);
                q.l2 = sx(parseL(s2, q.size) & msk(q.size), q.size);
                if (q.l1 > q.l2) {
                    long tmp = q.l1;
                    q.l1 = q.l2;
                    q.l2 = tmp;
                }
            }
        } else if (mode == M_UPBY || mode == M_DOWNBY) {
            if (q.isF) q.d1 = parseD(s1);
            else q.l1 = parseL(s1, 8);
        }
        return q;
    }

    // ---------------------------------------------------------------- matching

    static boolean matchFirst(long raw, Q q) {
        if (q.mode == M_EXACT) return raw == q.raw;
        if (q.isF) {
            double x = toD(raw, q.type);
            return x >= q.d1 && x <= q.d2;
        }
        long x = sx(raw, q.size);
        return x >= q.l1 && x <= q.l2;
    }

    static int cmp(long a, long b, Q q) {
        if (q.isF) {
            double x = toD(a, q.type);
            double y = toD(b, q.type);
            return x > y ? 1 : (x < y ? -1 : 0);
        }
        long x = sx(a, q.size);
        long y = sx(b, q.size);
        return x > y ? 1 : (x < y ? -1 : 0);
    }

    static boolean diffOk(long nw, long old, Q q, int sign) {
        if (q.isF) {
            double d = toD(nw, q.type) - toD(old, q.type);
            double want = sign * q.d1;
            return Math.abs(d - want) <= 1e-3 * Math.max(1.0, Math.abs(want));
        }
        long want = sx(old, q.size) + sign * q.l1;
        return (want & msk(q.size)) == nw;
    }

    static boolean matchNext(long nw, long old, Q q) {
        switch (q.mode) {
            case M_EXACT:
            case M_RANGE:
                return matchFirst(nw, q);
            case M_CHANGED:
                return nw != old;
            case M_SAME:
                return nw == old;
            case M_UP:
                return cmp(nw, old, q) > 0;
            case M_DOWN:
                return cmp(nw, old, q) < 0;
            case M_UPBY:
                return diffOk(nw, old, q, 1);
            case M_DOWNBY:
                return diffOk(nw, old, q, -1);
            default:
                return false;
        }
    }

    static boolean patMatch(byte[] b, int off, Q q) {
        for (int i = 0; i < q.pat.length; i++) {
            if (q.mask[i] != 0 && b[off + i] != q.pat[i]) return false;
        }
        return true;
    }

    // ---------------------------------------------------------------- regions

    static int classify(String path, boolean w) {
        String l = path.toLowerCase(Locale.ROOT);
        if (l.startsWith("[vvar") || l.startsWith("[vdso") || l.startsWith("[vsyscall") || l.startsWith("[uprobes")) return -1;
        if (l.contains("dmabuf") || l.contains("gralloc") || l.contains("kgsl") || l.contains("mali")
                || l.contains("nvmap") || l.contains("anon_inode")) return -1;
        if (l.contains("dalvik-") && !l.contains("jit") && !l.contains("linearalloc") && !l.contains("indirect")
                && !l.contains("card-table") && !l.contains("mark stack") && !l.contains("code-cache")) return 2;
        if (l.startsWith("/dev/")) {
            if (l.contains("ashmem") || l.startsWith("/dev/zero")) return G_OTHER;
            return -1;
        }
        if (l.contains("[stack")) return G_STACK;
        if (l.length() == 0 || l.startsWith("[anon:") || l.equals("[heap]")) return G_ANON;
        if (l.startsWith("/")) return w ? G_CDATA : G_OTHER;
        return G_OTHER;
    }

    static List<Region> regions(int groups, boolean ro) {
        List<Region> out = new ArrayList<Region>();
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader("/proc/self/maps"));
            String ln;
            while ((ln = br.readLine()) != null) {
                String[] p = ln.trim().split("\\s+", 6);
                if (p.length < 5) continue;
                String perm = p[1];
                if (perm.length() < 4 || perm.charAt(0) != 'r') continue;
                boolean w = perm.charAt(1) == 'w';
                if (!w && !ro) continue;
                String path = p.length > 5 ? p[5].trim() : "";
                int g = classify(path, w);
                if (g < 0 || (groups & g) == 0) continue;
                int dash = p[0].indexOf('-');
                Region r = new Region();
                r.s = Long.parseLong(p[0].substring(0, dash), 16);
                r.e = Long.parseLong(p[0].substring(dash + 1), 16);
                if (r.e > r.s) out.add(r);
            }
        } catch (Throwable t) {
            // return what we have
        } finally {
            if (br != null) {
                try {
                    br.close();
                } catch (Throwable t) {
                    // ignore
                }
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- scanning

    static void progReset(long total) {
        PROG.set(0);
        progTotal = total;
    }

    private static void scanNum(byte[] b, int avail, int limit, long base, Q q, Hits h, int step) {
        int sz = q.size;
        for (int i = 0; i < limit && i + sz <= avail; i += step) {
            long raw = rd(b, i, sz);
            if (matchFirst(raw, q)) h.add(base + i, raw);
        }
    }

    private static void scanPat(byte[] b, int avail, int limit, long base, Q q, Hits h) {
        byte[] p = q.pat;
        byte[] m = q.mask;
        int len = p.length;
        int anchor = 0;
        while (anchor < len && m[anchor] == 0) anchor++;
        if (anchor >= len) return;
        byte a0 = p[anchor];
        for (int i = 0; i < limit && i + len <= avail; i++) {
            if (b[i + anchor] != a0) continue;
            boolean ok = true;
            for (int k = 0; k < len; k++) {
                if (m[k] != 0 && b[i + k] != p[k]) {
                    ok = false;
                    break;
                }
            }
            if (ok) h.add(base + i, 0);
        }
    }

    private static Hits runTask(long[] t, Q q, int step, AtomicInteger cnt) {
        Hits h = new Hits();
        if (cancel || cnt.get() >= MAX_RESULTS) {
            PROG.addAndGet(t[1]);
            return h;
        }
        RandomAccessFile f = null;
        try {
            f = new RandomAccessFile("/proc/self/mem", "r");
            byte[] buf = TL.get();
            if (buf == null) {
                buf = new byte[SLICE + PAT_MAX + 16];
                TL.set(buf);
            }
            int len = (int) t[1];
            int want = (int) Math.min((long) len + (q.size - 1), t[2] - t[0]);
            int got = readFull(f, t[0], buf, want);
            if (got > 0) {
                if (q.type >= HEX) scanPat(buf, got, len, t[0], q, h);
                else scanNum(buf, got, len, t[0], q, h, step);
            }
        } catch (Throwable e) {
            // skip this slice
        } finally {
            closeQuiet(f);
        }
        cnt.addAndGet(h.n);
        PROG.addAndGet(t[1]);
        return h;
    }

    static Results firstScan(final Q q, int groups, boolean ro) throws Exception {
        if (!open()) throw new Exception("Cannot open /proc/self/mem: " + openError);
        List<Region> regs = regions(groups, ro);
        final List<long[]> tasks = new ArrayList<long[]>();
        long total = 0;
        for (Region r : regs) {
            for (long p = r.s; p < r.e; p += SLICE) {
                long ln = Math.min((long) SLICE, r.e - p);
                tasks.add(new long[]{p, ln, r.e});
                total += ln;
            }
        }
        if (tasks.isEmpty()) throw new Exception("No readable memory regions selected");
        progReset(total);
        final int step = q.type >= HEX ? 1 : q.size;
        final AtomicInteger cnt = new AtomicInteger();
        int nt = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors()));
        ExecutorService ex = Executors.newFixedThreadPool(nt);
        try {
            List<Future<Hits>> fs = new ArrayList<Future<Hits>>();
            for (final long[] t : tasks) {
                fs.add(ex.submit(new Callable<Hits>() {
                    public Hits call() {
                        return runTask(t, q, step, cnt);
                    }
                }));
            }
            List<Hits> all = new ArrayList<Hits>();
            int sum = 0;
            for (Future<Hits> f : fs) {
                Hits h = f.get();
                all.add(h);
                sum += h.n;
            }
            if (cancel) return null;
            int n = Math.min(sum, MAX_RESULTS);
            Results res = new Results();
            res.type = q.type;
            res.len = q.size;
            res.a = new long[n];
            res.v = new long[n];
            int k = 0;
            for (Hits h : all) {
                int c = Math.min(h.n, n - k);
                if (c <= 0) break;
                System.arraycopy(h.a, 0, res.a, k, c);
                System.arraycopy(h.v, 0, res.v, k, c);
                k += c;
                h.a = null;
                h.v = null;
            }
            res.n = k;
            res.capped = sum > MAX_RESULTS;
            return res;
        } finally {
            ex.shutdownNow();
        }
    }

    static Results nextScan(Results old, Q q) throws Exception {
        if (old == null || old.n == 0) throw new Exception("No results to refine");
        if (old.type != q.type) throw new Exception("Type differs from current results. Press CLEAR or switch the type back.");
        if (!open()) throw new Exception("Cannot open /proc/self/mem: " + openError);
        int n = old.n;
        progReset(n);
        long[] na = new long[n];
        long[] nv = new long[n];
        int k = 0;
        RandomAccessFile f = null;
        try {
            f = new RandomAccessFile("/proc/self/mem", "r");
            if (q.type >= HEX) {
                int plen = q.pat.length;
                byte[] pb = new byte[plen];
                for (int i = 0; i < n; i++) {
                    if (cancel) return null;
                    if (readFull(f, old.a[i], pb, plen) == plen && patMatch(pb, 0, q)) {
                        na[k] = old.a[i];
                        k++;
                    }
                    if ((i & 1023) == 0) PROG.set(i);
                }
            } else {
                int sz = q.size;
                byte[] buf = new byte[BLOCK];
                int i = 0;
                while (i < n) {
                    if (cancel) return null;
                    long base = old.a[i];
                    int j = i;
                    while (j + 1 < n && old.a[j + 1] + sz - base <= BLOCK) j++;
                    int span = (int) (old.a[j] + sz - base);
                    boolean block = readFull(f, base, buf, span) == span;
                    for (int m = i; m <= j; m++) {
                        long nw;
                        if (block) {
                            nw = rd(buf, (int) (old.a[m] - base), sz);
                        } else {
                            if (readFull(f, old.a[m], buf, sz) != sz) continue;
                            nw = rd(buf, 0, sz);
                        }
                        if (matchNext(nw, old.v[m], q)) {
                            na[k] = old.a[m];
                            nv[k] = nw;
                            k++;
                        }
                    }
                    i = j + 1;
                    PROG.set(i);
                }
            }
        } finally {
            closeQuiet(f);
        }
        Results r = new Results();
        r.type = q.type;
        r.len = q.size;
        r.a = Arrays.copyOf(na, k);
        r.v = Arrays.copyOf(nv, k);
        r.n = k;
        return r;
    }

    // ---------------------------------------------------------------- formatting / encoding

    static String fmt(int type, byte[] b, int len) {
        try {
            if (type <= LONG) {
                int sz = size(type);
                return Long.toString(sx(rd(b, 0, sz), sz));
            }
            if (type == FLOAT) return Float.toString(Float.intBitsToFloat((int) rd(b, 0, 4)));
            if (type == DOUBLE) return Double.toString(Double.longBitsToDouble(rd(b, 0, 8)));
            if (type == HEX) return hexBytes(b, 0, len);
            return new String(b, 0, len, type == UTF8 ? "UTF-8" : "UTF-16LE");
        } catch (Throwable t) {
            return "?";
        }
    }

    static String fmtAt(long addr, int type, int len) {
        byte[] b = new byte[Math.max(len, 8)];
        int g = readAt(addr, b, len);
        if (g != len) return "??";
        return fmt(type, b, len);
    }

    static byte[] enc(int type, String s) throws Exception {
        if (type == HEX) {
            Q q = new Q();
            parseHex(s, q);
            for (byte m : q.mask) {
                if (m == 0) throw new Exception("No ?? wildcards when writing");
            }
            return q.pat;
        }
        if (type == UTF8 || type == UTF16) {
            if (s == null || s.length() == 0) throw new Exception("Enter text");
            return s.getBytes(type == UTF8 ? "UTF-8" : "UTF-16LE");
        }
        int sz = size(type);
        long raw;
        if (type == FLOAT) raw = Float.floatToIntBits((float) parseD(s)) & 0xFFFFFFFFL;
        else if (type == DOUBLE) raw = Double.doubleToLongBits(parseD(s));
        else raw = parseL(s, sz);
        byte[] b = new byte[sz];
        for (int i = 0; i < sz; i++) b[i] = (byte) (raw >>> (8 * i));
        return b;
    }

    // ---------------------------------------------------------------- saved list + freezer

    static Item addSaved(long addr, int type, int len) {
        for (Item x : SAVED) {
            if (x.addr == addr && x.type == type) return x;
        }
        Item it = new Item();
        it.addr = addr;
        it.type = type;
        it.len = len;
        SAVED.add(it);
        return it;
    }

    static synchronized void ensureFreezer() {
        if (freezer != null && freezer.isAlive()) return;
        freezer = new Thread(new Runnable() {
            public void run() {
                while (true) {
                    boolean any = false;
                    for (Item it : SAVED) {
                        byte[] fz = it.fz;
                        if (!it.frozen || fz == null) continue;
                        any = true;
                        byte[] cur = new byte[fz.length];
                        int g = readAt(it.addr, cur, fz.length);
                        if (g != fz.length || !Arrays.equals(cur, fz)) writeAt(it.addr, fz);
                    }
                    try {
                        Thread.sleep(any ? freezeMs : 300);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }, "memscan-freeze");
        freezer.setDaemon(true);
        freezer.start();
    }
}
