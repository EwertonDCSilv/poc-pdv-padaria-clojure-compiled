// Diagnostic only: isolate method enumeration from JNI and network costs.
import cljn.bridge.Invoke;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.util.ArrayList;

public class InteropCost {
    private static volatile long sink;

    public static void main(String[] args) throws Throwable {
        int n = 100_000;
        ArrayList<Object> target = new ArrayList<>();
        target.add("one");
        Method cached = ArrayList.class.getMethod("size");
        Object[] empty = new Object[0];
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId();
        System.out.println("methods=" + ArrayList.class.getMethods().length);
        for (int round = -3; round < 7; round++) {
            for (int order = 0; order < 2; order++) {
                boolean cache = (round + order) % 2 == 0;
                long bytes = bean.getThreadAllocatedBytes(thread);
                long start = System.nanoTime();
                long sum = 0;
                for (int i = 0; i < n; i++) {
                    Object result = cache ? cached.invoke(target, empty)
                                          : Invoke.call(target, "size", empty);
                    sum += ((Number) result).longValue();
                }
                long nanos = System.nanoTime() - start;
                bytes = bean.getThreadAllocatedBytes(thread) - bytes;
                sink = sum;
                if (sum != n) throw new AssertionError(sum);
                if (round >= 0) System.out.printf(
                    "{\"round\":%d,\"mode\":\"%s\",\"calls\":%d,\"ns_per_call\":%.3f,\"bytes_per_call\":%.3f,\"checksum\":%d}%n",
                    round, cache ? "cached-method-control" : "v4-resolver", n,
                    (double) nanos / n, (double) bytes / n, sum);
            }
        }
    }
}
