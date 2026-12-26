package asia.myaplikasi.equalizer;

/** Kira pelarasan EQ daripada imbangan bunyi lagu: 10 jalur oktaf, 31 Hz hingga 16 kHz. */
class AutoMath {
    /** Imbangan biasa rakaman muzik, tenaga setiap oktaf dalam dB. */
    static final double[] TARGET = {-3, 0, -1, -3, -5, -7, -10, -13, -17, -24};
    static final float MAX = 4;
    private final double[] sum = new double[10];
    int n;

    void reset() { java.util.Arrays.fill(sum, 0); n = 0; }

    /** Tambah satu tangkapan. Setiap tangkapan disamakan jumlah tenaganya, supaya bahagian kuat tidak menguasai. */
    void add(double[] power) {
        double t = 0;
        for (double p : power) t += p;
        if (t <= 0) return;
        for (int i = 0; i < 10; i++) sum[i] += power[i] / t;
        n++;
    }

    float[] fix() {
        double[] d = new double[10];
        double mid = 0;
        for (int i = 0; i < 10; i++) d[i] = 10 * Math.log10(sum[i] / Math.max(1, n) + 1e-5) - TARGET[i];
        d[0] = d[1];                       // analisis tidak cukup halus untuk mengasingkan 31 dan 62 Hz
        for (int i = 2; i <= 7; i++) mid += d[i] / 6;
        double[] f = new double[10];
        for (int i = 0; i < 10; i++) f[i] = -(d[i] - mid) * 0.5;
        f[9] = Math.min(f[9], f[8]);       // jangan angkat desis yang tidak dapat diukur dengan tepat
        float[] r = new float[10];
        double mean = 0;
        for (int i = 0; i < 10; i++) {
            double a = f[Math.max(0, i - 1)], b = f[Math.min(9, i + 1)];
            r[i] = (float) Math.max(-MAX, Math.min(MAX, a * .25 + f[i] * .5 + b * .25));
            mean += r[i] / 10;
        }
        for (int i = 0; i < 10; i++) r[i] = Math.round(Math.max(-MAX, Math.min(MAX, r[i] - mean)) * 10) / 10f;
        for (int i = 0; i < 4; i++) r[i] = Math.max(0, r[i]);   // bass "dum dum" pilihan pengguna tidak pernah dikurangkan
        return r;
    }
}
