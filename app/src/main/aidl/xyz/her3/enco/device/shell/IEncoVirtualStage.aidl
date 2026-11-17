package xyz.her3.enco.device.shell;

import xyz.her3.enco.device.shell.ShellFrame;

interface IEncoVirtualStage {
    int getDisplayId();
    boolean launchPackage(String packageName);
    @nullable ShellFrame observe();
    boolean tap(long frameId, int x, int y);
    boolean longPress(long frameId, int x, int y);
    boolean swipe(long frameId, int fromX, int fromY, int toX, int toY);
    boolean setText(long frameId, in int[] path, String text, boolean submit);
    boolean back(long frameId);
    void close();
}
