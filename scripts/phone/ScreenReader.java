import android.app.UiAutomation;
import android.graphics.Point;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.File;
import java.io.PrintStream;
import java.nio.file.Files;

/**
 * Runs on a simulated phone and reads its screen for phone_check.py: one XML description per letter of input.
 * The letter is T after a tap or anything else that may change the screen, and R to only read it again. M reads a screen
 * that never stands still, such as one with a countdown.
 * Android's own `uiautomator dump` gives the same XML, but starts from nothing each time, which takes seconds.
 */
public class ScreenReader {
    // The same as `uiautomator dump`: nothing on screen may have changed for this long.
    private static final int QUIET_MS = 1000;

    public static void main(String[] args) throws Exception {
        // These classes come with Android, but aren't in the kit that apps are built with.
        Class<?> wrapperClass = Class.forName("com.android.uiautomator.core.UiAutomationShellWrapper");
        Object wrapper = wrapperClass.getConstructor().newInstance();
        wrapperClass.getMethod("connect").invoke(wrapper);
        wrapperClass.getMethod("setCompressedLayoutHierarchy", boolean.class).invoke(wrapper, true);
        UiAutomation phone = (UiAutomation) wrapperClass.getMethod("getUiAutomation").invoke(wrapper);
        java.lang.reflect.Method dump = Class.forName("com.android.uiautomator.core.AccessibilityNodeInfoDumper")
            .getMethod("dumpWindowToFile", AccessibilityNodeInfo.class, File.class, int.class, int.class, int.class);
        File file = new File("/data/local/tmp/screen.xml");
        PrintStream out = System.out;
        int letter;
        while ((letter = System.in.read()) != -1) {
            byte[] xml = new byte[0];
            try {
                // The screen can take a moment to react. Without this, the page from before the tap would look finished.
                if (letter != 'R') Thread.sleep(QUIET_MS);
                if (letter != 'M') phone.waitForIdle(QUIET_MS, 10_000);
                phone.clearCache();
                AccessibilityNodeInfo root = phone.getRootInActiveWindow();
                if (root != null) {
                    file.delete();
                    dump.invoke(null, root, file, 0, 1280, 2856);
                    xml = Files.readAllBytes(file.toPath());
                }
            } catch (Exception e) {
                System.err.println(e); // Still busy moving. The check asks again.
            }
            out.println(xml.length);
            out.write(xml);
            out.flush();
        }
        System.exit(0);
    }
}
