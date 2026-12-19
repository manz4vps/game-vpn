package hev.htproxy;

public class TProxyService {
    static { System.loadLibrary("hev-socks5-tunnel"); }
    public static native void TProxyStartService(String configPath, int fd);
    public static native void TProxyStopService();
    // WAJIB dideklarasikan: library native mendaftarkan 3 method, kalau kurang bisa gagal load
    public static native long[] TProxyGetStats();
}
