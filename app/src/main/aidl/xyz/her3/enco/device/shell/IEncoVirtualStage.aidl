package xyz.her3.enco.device.shell;

import xyz.her3.enco.device.shell.ShellFrame;

interface IEncoVirtualStage {
    const int NODE_ACTION_TAP = 1;
    const int NODE_ACTION_LONG_PRESS = 2;
    const int NODE_ACTION_SCROLL_FORWARD = 3;
    const int NODE_ACTION_SCROLL_BACKWARD = 4;

    int getDisplayId();
    boolean launchPackage(String packageName);
    @nullable ShellFrame observe();
    int tap(long frameId, int x, int y);
    int longPress(long frameId, int x, int y);
    int swipe(long frameId, int fromX, int fromY, int toX, int toY);
    int setText(long frameId, in int[] path, String text, boolean submit, boolean allowUnpreserved);
    int back(long frameId);
    void close();
    int performNodeAction(long frameId, in int[] path, int action);
}
