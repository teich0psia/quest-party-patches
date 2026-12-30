import dalvik.system.PathClassLoader;

/** Loads classes of an APK with the ART verifier of the device. Usage: VerifyClasses <apk> <class>... */
public class VerifyClasses {
    public static void main(String[] args) {
        ClassLoader loader = new PathClassLoader(args[0], VerifyClasses.class.getClassLoader());
        int failures = 0;
        for (int i = 1; i < args.length; i++) {
            try {
                Class.forName(args[i], true, loader);
            } catch (Throwable t) {
                failures++;
                System.out.println("FAIL " + args[i] + ": " + t);
            }
        }
        System.out.println((args.length - 1 - failures) + " classes verified, " + failures + " failed");
        System.exit(failures == 0 ? 0 : 1);
    }
}
