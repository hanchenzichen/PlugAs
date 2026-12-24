// SPDX-License-Identifier: GPL-3.0-only
import java.io.File;
import java.io.FileInputStream;
import java.util.Collections;
import org.codehaus.mojo.animal_sniffer.SignatureChecker;
import org.codehaus.mojo.animal_sniffer.logging.PrintWriterLogger;

/** Reports calls to methods that the given Android version doesn't have. Used by build-apk.sh. */
public class ApiCheck {
    public static void main(String[] args) throws Exception {
        java.util.Set<String> own = java.util.Set.of("app.plugas.*", "kotlin.*", "org.jetbrains.annotations.*");
        SignatureChecker checker = new SignatureChecker(new FileInputStream(args[0]), own, new PrintWriterLogger(System.out));
        checker.setAnnotationTypes(java.util.List.of("app.plugas.ui.SinceApi"));
        checker.setSourcePath(Collections.emptyList());
        checker.process(new File(args[1]));
        System.out.println(checker.isSignatureBroken() ? "api broken" : "api ok");
    }
}
