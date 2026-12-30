package okhttp3.internal.platform.android;

/** PocketCode replacement for the logging adapter in OkHttp 4.12.0.
 * No message rendering or platform log calls. Used by the packaged dependency and release builds. */
public final class AndroidLog {
    public static final AndroidLog INSTANCE=new AndroidLog();
    private AndroidLog(){}
    private static final java.util.logging.Logger http=java.util.logging.Logger.getLogger("okhttp3");
    public final void enable(){http.setUseParentHandlers(false);http.setLevel(java.util.logging.Level.OFF);}
    public final void androidLog$okhttp(String tag,int priority,String message,Throwable cause){}
}
