// SPDX-License-Identifier: Apache-2.0
package android.view;

/** Per-window extended-P3 release. Never retain a buffer or an old frame. */
final class ShengHdrRelease implements Runnable, java.util.concurrent.Executor {
    private final ViewRootImpl root;
    private ThreadedRenderer renderer;
    private float ratio = 1f;
    private boolean wasHdr;

    private final HdrRenderState owner;

    ShengHdrRelease(ViewRootImpl root, HdrRenderState owner) {
        this.root = root;
        this.owner = owner;
    }

    boolean defer(int mode, float current) {
        boolean eligible = wasHdr && mode == android.content.pm.ActivityInfo.COLOR_MODE_DEFAULT;
        wasHdr = mode == android.content.pm.ActivityInfo.COLOR_MODE_HDR;
        if (renderer != null) {
            if (mode == android.content.pm.ActivityInfo.COLOR_MODE_DEFAULT
                    && renderer == root.mAttachInfo.mThreadedRenderer) return true;
            // Caller immediately sets the new mode. Never force SDR on re-entry.
            cancel();
            owner.stopListening();
            owner.forceUpdateHdrSdrRatio();
            root.invalidate();
        }
        if (!eligible || root.mDisplay.getDisplayId() != Display.DEFAULT_DISPLAY
                || root.mDisplay.getState() != Display.STATE_ON) return false;
        ratio = Math.min(current, root.mDisplay.getHdrSdrRatio());
        if (!Float.isFinite(ratio) || ratio <= 1.01f) return false;
        renderer = root.mAttachInfo.mThreadedRenderer;
        // Only a failsafe for missing display callbacks, not an animation timer.
        root.mHandler.postDelayed(this, 2200);
        return true;
    }

    boolean active() { return renderer != null; }

    // Still run on the window thread, but don't strand a display callback
    // behind the sync barrier installed for the very traversal it should feed.
    @Override public void execute(Runnable callback) {
        android.os.Message message = android.os.Message.obtain(root.mHandler, callback);
        message.setAsynchronous(true);
        root.mHandler.sendMessage(message);
    }

    boolean syncFrame() {
        return (wasHdr || active()) && root.mDisplay.getDisplayId() == Display.DEFAULT_DISPLAY;
    }

    float sample() {
        float next = root.mDisplay.getHdrSdrRatio();
        if (renderer != root.mAttachInfo.mThreadedRenderer || !Float.isFinite(next)
                || next <= 1.01f || root.mDisplay.getState() != Display.STATE_ON) {
            finish();
            return 1f;
        }
        return ratio = Math.min(ratio, next);
    }

    private void cancel() {
        root.mHandler.removeCallbacks(this);
        renderer = null;
        ratio = 1f;
    }

    void finish() {
        if (renderer == null) return;
        if (renderer == root.mAttachInfo.mThreadedRenderer) {
            renderer.setColorMode(android.content.pm.ActivityInfo.COLOR_MODE_DEFAULT);
        }
        cancel();
    }

    public void run() {
        if (!active()) return;
        finish();
        owner.stopListening();
        owner.forceUpdateHdrSdrRatio();
        root.invalidate();
    }
}
