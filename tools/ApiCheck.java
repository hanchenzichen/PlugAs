// SPDX-License-Identifier: GPL-3.0-only
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.codehaus.mojo.animal_sniffer.SignatureChecker;
import org.codehaus.mojo.animal_sniffer.logging.PrintWriterLogger;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Reports calls to methods that the oldest supported Android doesn't have, and habits that the
 * newest one (18, in beta) no longer forgives. Used by build-apk.sh.
 */
public class ApiCheck {
    static boolean habits = false;

    static void bad(String where, String what) {
        habits = true;
        System.out.println(where + ": " + what);
    }

    static void newest(String jar) throws Exception {
        try (ZipFile zip = new ZipFile(jar)) {
            for (ZipEntry e : Collections.list(zip.entries())) {
                if (!e.getName().endsWith(".class")) continue;
                final String name = e.getName();
                final boolean own = name.startsWith("app/plugas/");
                try (InputStream in = zip.getInputStream(e)) {
                    new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
                        @Override public void visitPermittedSubclass(String sub) {
                            bad(name, "sealed class, checked strictly since Android 18");
                        }
                        @Override public MethodVisitor visitMethod(int a, String m, String d, String s, String[] x) {
                            return new MethodVisitor(Opcodes.ASM9) {
                                @Override public void visitMethodInsn(int op, String owner, String method, String desc, boolean itf) {
                                    String call = owner + "." + method;
                                    if (owner.startsWith("android/hardware/Camera")) bad(name, call + ": switched off for apps built for Android 18");
                                    if (!own) return;
                                    if (method.equals("setAccessible") || call.startsWith("java/lang/Class.getDeclared"))
                                        bad(name, call + ": private fields and methods can disappear");
                                    if (call.equals("java/lang/System.gc")) bad(name, call + ": Android 18 collects by itself");
                                    if (owner.equals("android/content/pm/PackageManager") && (method.contains("addPermission") || method.equals("removePermission")))
                                        bad(name, call + ": does nothing any more");
                                }
                            };
                        }
                    }, 0);
                }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        java.util.Set<String> own = java.util.Set.of("app.plugas.*", "kotlin.*", "org.jetbrains.annotations.*");
        SignatureChecker checker = new SignatureChecker(new FileInputStream(args[0]), own, new PrintWriterLogger(System.out));
        checker.setAnnotationTypes(java.util.List.of("app.plugas.ui.SinceApi"));
        checker.setSourcePath(Collections.emptyList());
        checker.process(new File(args[1]));
        newest(args[1]);
        System.out.println(checker.isSignatureBroken() || habits ? "api broken" : "api ok");
    }
}
