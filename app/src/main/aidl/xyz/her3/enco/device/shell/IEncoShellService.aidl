package xyz.her3.enco.device.shell;

import xyz.her3.enco.device.shell.ScreenFrame;
import xyz.her3.enco.device.shell.SettingsFrame;
import xyz.her3.enco.device.shell.ShellFrame;
import xyz.her3.enco.device.shell.IEncoVirtualStage;

interface IEncoShellService {
    const int APP_SETTINGS = 1;
    const int APP_WECHAT = 2;
    const int APP_GMAIL = 3;

    int getProcessUid() = 0;
    @nullable ScreenFrame captureScreen() = 1;
    boolean tap(long frameId, int x, int y) = 2;
    boolean swipe(long frameId, int fromX, int fromY, int toX, int toY) = 3;
    boolean pressBack() = 4;
    boolean pressHome() = 5;
    @nullable SettingsFrame observeSettings() = 6;
    boolean performSettingsAction(long frameId, int target, int command) = 7;
    boolean pasteWeChatText(long frameId, String text) = 8;
    boolean launchApp(int app) = 10;
    int grantSelfPermissions() = 11;
    @nullable ShellFrame observeMainScreen() = 12;
    boolean longPress(long frameId, int x, int y) = 13;
    boolean pressKey(int keyCode) = 14;
    boolean launchPackage(String packageName) = 15;
    boolean setText(long frameId, in int[] path, String text) = 16;
    @nullable String observeGmail() = 17;
    boolean actInGmail(long frameId, int target, @nullable String query) = 18;
    boolean reconnectScreenshotAccessibility() = 19;
    void watchScreenshotClient(IBinder client) = 20;
    boolean submitMainScreenText(long frameId, in int[] path, String text) = 21;
    boolean backOnMainScreen(long frameId) = 22;
    @nullable IEncoVirtualStage openVirtualStage(IBinder owner, in String[] packages) = 23;
    void destroy() = 16777114;
}
