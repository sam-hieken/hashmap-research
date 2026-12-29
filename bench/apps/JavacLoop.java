import java.nio.file.*;
import java.util.*;
import javax.tools.*;

/** Compiles the same sources again and again in one JVM, as build daemons do. usage: java JavacLoop.java times outputDir classPath fileWithSourceNames     Prints ms per compilation. */
public class JavacLoop {
    public static void main(String[] a) throws Exception {
        JavaCompiler c = ToolProvider.getSystemJavaCompiler();
        List<String> files = Files.readAllLines(Path.of(a[3])), options = List.of("-proc:none", "-nowarn", "-XDsuppressNotes", "-g", "-encoding", "utf8", "-cp", a[2], "-d", a[1]);
        for (int i = Integer.parseInt(a[0]); i > 0; i--) {
            long t = System.nanoTime();
            StandardJavaFileManager m = c.getStandardFileManager(null, null, null);
            if (!c.getTask(null, m, d -> { if (d.getKind() == Diagnostic.Kind.ERROR) System.err.println(d); }, options, null, m.getJavaFileObjectsFromStrings(files)).call())
                throw new AssertionError("does not compile");
            m.close();
            System.out.println("ms " + (System.nanoTime() - t) / 1_000_000);
        }
    }
}
