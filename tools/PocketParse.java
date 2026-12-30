import com.sun.source.util.JavacTask;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.tools.*;

/** Compiled for the separate local OpenJDK, never linked by Android or loaded from a project. */
public final class PocketParse {
    public static void main(String[] args) throws Exception {
        if (args.length == 0 || args.length > 24) System.exit(2);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) System.exit(2);
        DiagnosticCollector<JavaFileObject> log = new DiagnosticCollector<>();
        try (StandardJavaFileManager files = compiler.getStandardFileManager(log, Locale.ROOT,
                StandardCharsets.UTF_8)) {
            JavacTask task = (JavacTask) compiler.getTask(null, files, log,
                    Arrays.asList("-proc:none", "-Xmaxerrs", "20"), null,
                    files.getJavaFileObjects(args));
            task.parse();
        }
        boolean failed = false;
        for (Diagnostic<? extends JavaFileObject> d : log.getDiagnostics()) {
            if (d.getKind()!=Diagnostic.Kind.ERROR) continue;
            failed = true;
            String name = d.getSource()==null ? "Java" : new File(d.getSource().getName()).getName();
            System.err.println(name + ":" + d.getLineNumber() + ":" + d.getColumnNumber()
                    + " " + d.getCode());
        }
        if (failed) System.exit(3);
    }
}
