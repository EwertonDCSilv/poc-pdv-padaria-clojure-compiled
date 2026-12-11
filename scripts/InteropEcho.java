// Identity operation to isolate copied-string boundary costs in native probes.
package bench;

public final class InteropEcho {
    private InteropEcho() {}
    public static String echo(String text) { return text; }
    public static long nanos() { return System.nanoTime(); }
}
