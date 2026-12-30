import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.SparseArray;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

/**
 * Finds and presses views by their text, in every window including the panels of an immersive environment, where
 * "input tap" does not arrive. Run with app_process as the shell user.
 * Usage: Ui dump | ids | click TEXT_OR_ID | set TEXT_OF_FIELD NEW_TEXT      (#name is an id, TEXT* a beginning)
 */
public class Ui {
    static String command, target;

    public static void main(String[] args) throws Exception {
        command = args[0];
        target = args.length > 1 ? args[1] : null;
        HandlerThread thread = new HandlerThread("ui");
        thread.start();
        Class<?> connection = Class.forName("android.app.UiAutomationConnection");
        UiAutomation automation = (UiAutomation) UiAutomation.class
                .getDeclaredConstructor(Looper.class, Class.forName("android.app.IUiAutomationConnection"))
                .newInstance(thread.getLooper(), connection.getDeclaredConstructor().newInstance());
        // Keeps the accessibility services of the user running.
        UiAutomation.class.getMethod("connect", int.class).invoke(automation, 1);
        int result = 1;
        try {
            AccessibilityServiceInfo info = automation.getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            automation.setServiceInfo(info);
            Thread.sleep(400);
            SparseArray<List<AccessibilityWindowInfo>> displays = automation.getWindowsOnAllDisplays();
            for (int i = 0; i < displays.size() && result != 0; i++) {
                for (AccessibilityWindowInfo window : displays.valueAt(i)) {
                    AccessibilityNodeInfo root = window.getRoot();
                    if (root == null) continue;
                    if (command.equals("dump")) System.out.println("== display " + displays.keyAt(i) + " " + root.getPackageName());
                    if (visit(root, args)) { result = 0; break; }
                }
            }
        } finally {
            UiAutomation.class.getMethod("disconnect").invoke(automation);
        }
        boolean isList = command.equals("dump") || command.equals("ids");
        if (!isList) System.out.println(result == 0 ? "done" : "not found: " + target);
        System.exit(isList ? 0 : result);
    }

    static boolean visit(AccessibilityNodeInfo node, String[] args) {
        String text = node.getText() != null ? node.getText().toString()
                : node.getContentDescription() != null ? node.getContentDescription().toString()
                : node.getHintText() != null ? node.getHintText().toString() : "";
        String id = node.getViewIdResourceName() == null ? "" : node.getViewIdResourceName().replaceAll(".*/", "#");
        if (command.equals("ids")) {
            if (!id.isEmpty()) System.out.println(id + (node.isClickable() ? " C" : "") + (node.isVisibleToUser() ? "" : " hidden"));
        } else if (command.equals("dump")) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            if (!text.isEmpty() && node.isVisibleToUser()) {
                System.out.println(text.substring(0, Math.min(70, text.length())).replace('\n', ' ') + " | "
                        + bounds.toShortString() + (node.isClickable() ? " C" : ""));
            }
        } else if (text.equals(target) || id.equals(target) || (target.endsWith("*") && text.startsWith(target.substring(0, target.length() - 1)))) {
            if (command.equals("set")) {
                Bundle value = new Bundle();
                value.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, args[2]);
                return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, value);
            }
            for (AccessibilityNodeInfo n = node; n != null; n = n.getParent()) {
                if (n.isClickable()) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null && visit(child, args)) return true;
        }
        return false;
    }
}
