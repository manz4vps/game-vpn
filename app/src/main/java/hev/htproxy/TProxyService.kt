package hev.htproxy
// Nama package/class harus persis ini, sesuai JNI di libhev-socks5-tunnel.so
object TProxyService {
    init { System.loadLibrary("hev-socks5-tunnel") }
    @JvmStatic external fun TProxyStartService(configPath: String, fd: Int)
    @JvmStatic external fun TProxyStopService()
}
