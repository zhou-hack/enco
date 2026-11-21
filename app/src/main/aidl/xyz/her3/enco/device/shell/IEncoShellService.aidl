package xyz.her3.enco.device.shell;

import xyz.her3.enco.device.shell.ScreenFrame;
import xyz.her3.enco.device.shell.SettingsFrame;
import xyz.her3.enco.device.shell.ShellFrame;
import xyz.her3.enco.device.shell.IEncoVirtualStage;

interface IEncoShellService {
    const int APP_SETTINGS = 1;
    const int APP_WECHAT = 2;
    const int APP_GMAIL = 3;
    const int NODE_ACTION_TAP = 1;
    const int NODE_ACTION_LONG_PRESS = 2;
    const int NODE_ACTION_SCROLL_FORWARD = 3;
    const int NODE_ACTION_SCROLL_BACKWARD = 4;
    const int TEXT_INPUT_FAILED = 0;
    const int TEXT_INPUT_SUCCEEDED = 1;
    const int TEXT_INPUT_CLIPBOARD_UNSAFE = 2;
    const int TEXT_INPUT_UNKNOWN = 3;
    const int TEXT_INPUT_TARGET_CHANGED = 4;
    const int TEXT_INPUT_AUTOMATION_UNAVAILABLE = 5;
    const int TEXT_INPUT_INJECTION_FAILED = 6;
    const int ACTION_FAILED = 0;
    const int ACTION_DISPATCHED = 1;
    const int ACTION_TARGET_CHANGED = 2;
    const int ACTION_AUTOMATION_UNAVAILABLE = 3;
    const int ACTION_INJECTION_FAILED = 4;
    const int ACTION_UNKNOWN = 5;

    int getProcessUid() = 0;
    @nullable ScreenFrame captureScreen() = 1;
    int tap(long frameId, int x, int y) = 2;
    int swipe(long frameId, int fromX, int fromY, int toX, int toY) = 3;
    boolean pressBack() = 4;
    boolean pressHome() = 5;
    @nullable SettingsFrame observeSettings() = 6;
    boolean performSettingsAction(long frameId, int target, int command) = 7;
    boolean pasteWeChatText(long frameId, String text) = 8;
    boolean launchApp(int app) = 10;
    int grantSelfPermissions() = 11;
    @nullable ShellFrame observeMainScreen() = 12;
    int longPress(long frameId, int x, int y) = 13;
    boolean pressKey(int keyCode) = 14;
    boolean launchPackage(String packageName) = 15;
    int setText(long frameId, in int[] path, String text, boolean allowUnpreserved) = 16;
    @nullable String observeGmail() = 17;
    boolean actInGmail(long frameId, int target, @nullable String query) = 18;
    boolean reconnectScreenshotAccessibility() = 19;
    void watchScreenshotClient(IBinder client) = 20;
    int submitMainScreenText(long frameId, in int[] path, String text, boolean allowUnpreserved) = 21;
    int backOnMainScreen(long frameId) = 22;
    @nullable IEncoVirtualStage openVirtualStage(IBinder owner, in String[] packages) = 23;
    int performNodeAction(long frameId, in int[] path, int action) = 24;
    boolean grantAccessibilityRecovery() = 25;
    void destroy() = 16777114;
}
