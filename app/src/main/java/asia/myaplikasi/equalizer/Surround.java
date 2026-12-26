package asia.myaplikasi.equalizer;

/**
 * Kiraan surround. Mod: 0 mati, 1 3D (luas), 2 4D (bergerak), 3 5D (luas, bergerak perlahan, dan gema bilik).
 * Bass di bawah kira-kira 150 Hz sentiasa di tengah.
 */
class Surround {
    /** Beza EQ kiri dan kanan yang saling melengkapi: mono pun terasa merebak, tetapi jumlahnya seimbang. */
    static float spread(int mode, float depth, int ch, float hz, int band) {
        if (mode == 0 || hz < 400) return 0;
        float d = depth * (mode == 2 ? 0.2f : 0.35f) * ((band / 2) % 2 == 0 ? 1 : -1);
        return ch == 0 ? d : -d;
    }

    static float seconds(int mode) { return mode == 3 ? 16 : 9; }

    /** Gain dB untuk [saluran][jalur pemampat] pada satu saat putaran. Jalur 0 (bass) sentiasa 0. */
    static float[][] move(int mode, float depth, double phase) {
        float[][] g = new float[2][4];
        if (mode < 2) return g;
        double p = Math.sin(phase) * depth / 10 * (mode == 3 ? 0.6 : 0.95), a = (p + 1) * Math.PI / 4;
        float l = db(Math.sqrt(2) * Math.cos(a)), r = db(Math.sqrt(2) * Math.sin(a));
        float back = (float) (-Math.max(0, -Math.cos(phase)) * depth * 0.35);   // di belakang kepala: treble lebih malap
        for (int b = 1; b < 4; b++) {
            float w = b == 1 ? 0.6f : 1;
            g[0][b] = l * w + (b == 3 ? back : 0);
            g[1][b] = r * w + (b == 3 ? back : 0);
        }
        return g;
    }

    private static float db(double x) { return (float) Math.max(-14, 20 * Math.log10(Math.max(1e-3, x))); }
}
