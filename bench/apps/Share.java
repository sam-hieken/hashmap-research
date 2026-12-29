import java.nio.file.Path;
import java.util.*;
import jdk.jfr.consumer.*;

/**
 * How much of its CPU time a program spends in java.util.HashMap (and LinkedHashMap, HashSet, which use it), from samples of the JVM's flight recorder.
 * usage: java Share.java recording.jfr     Prints: samples, % in HashMap's own code, % in hashCode/equals/compareTo called by it.
 */
public class Share {
    public static void main(String[] a) throws Exception {
        int all = 0, own = 0, called = 0;
        Map<String, Integer> methods = new HashMap<>();
        try (RecordingFile f = new RecordingFile(Path.of(a[0]))) {
            while (f.hasMoreEvents()) {
                RecordedEvent e = f.readEvent();
                if (!e.getEventType().getName().equals("jdk.ExecutionSample") || e.getStackTrace() == null)
                    continue;
                all++;
                List<RecordedFrame> s = e.getStackTrace().getFrames();
                for (int i = 0; i < Math.min(5, s.size()); i++) {
                    RecordedMethod m = s.get(i).getMethod();
                    if (isMap(m)) {
                        if (i == 0)
                            own++;
                        else
                            called++;
                        methods.merge(m.getType().getName().replace("java.util.", "") + "." + m.getName(), 1, Integer::sum);
                        break;
                    }
                    if (!Set.of("hashCode", "equals", "compareTo", "compare", "inflated", "newString", "isLatin1").contains(m.getName()))
                        break;
                }
            }
        }
        List<String> top = methods.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(5).map(Object::toString).toList();
        System.out.printf(Locale.ROOT, "%d %.1f %.1f %s%n", all, 100.0 * own / all, 100.0 * called / all, top);
    }

    static boolean isMap(RecordedMethod m) {
        String c = m.getType().getName();
        return c.startsWith("java.util.HashMap") || c.startsWith("java.util.LinkedHashMap") || c.startsWith("java.util.HashSet");
    }
}
