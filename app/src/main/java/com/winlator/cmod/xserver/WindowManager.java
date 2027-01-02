package com.winlator.cmod.xserver;

import android.util.SparseArray;

import com.winlator.cmod.xconnector.XInputStream;
import com.winlator.cmod.xserver.errors.BadIdChoice;
import com.winlator.cmod.xserver.errors.BadMatch;
import com.winlator.cmod.xserver.errors.XRequestError;
import com.winlator.cmod.xserver.events.ConfigureNotify;
import com.winlator.cmod.xserver.events.ConfigureRequest;
import com.winlator.cmod.xserver.events.DestroyNotify;
import com.winlator.cmod.xserver.events.Event;
import com.winlator.cmod.xserver.events.Expose;
import com.winlator.cmod.xserver.events.MapNotify;
import com.winlator.cmod.xserver.events.MapRequest;
import com.winlator.cmod.xserver.events.ReparentNotify;
import com.winlator.cmod.xserver.events.ResizeRequest;
import com.winlator.cmod.xserver.events.UnmapNotify;

import java.util.ArrayList;
import java.util.List;

public class WindowManager extends XResourceManager {
    /**
     * A desktop (a window manager runs) rather than a bare session: a request of the client that holds the redirect is carried
     * out as it is, and a window that is configured without a change is not announced. A bare session keeps what it had.
     */
    public volatile boolean desktopSession;
    public enum FocusRevertTo {NONE, POINTER_ROOT, PARENT}
    public final Window rootWindow;
    private final SparseArray<Window> windows = new SparseArray<>();
    public final DrawableManager drawableManager;
    private Window focusedWindow;
    private FocusRevertTo focusRevertTo = FocusRevertTo.NONE;
    private final ArrayList<Window> focusHistory = new ArrayList<>();
    private Window protectedGameWindow;
    private final ArrayList<OnWindowModificationListener> onWindowModificationListeners = new ArrayList<>();

    public interface OnWindowModificationListener {
        default void onCreateWindow(Window window, Window parent) {}
        
        default void onMapWindow(Window window) {}

        default void onUnmapWindow(Window window) {}
        
        default void onDestroyWindow(Window window) {}

        default void onChangeWindowZOrder(Window.StackMode stackMode, Window window, Window sibling) {}

        default void onUpdateWindowContent(Window window) {}
        
        default void onUpdateWindowContentDirect(Window window, Drawable drawable) {}

        default void onUpdateWindowGeometry(Window window, boolean resized) {}

        default void onUpdateWindowAttributes(Window window, Bitmask mask) {}

        default void onModifyWindowProperty(Window window, Property property) {}
        
        default void onReparentWindow(Window window, Window newParent, short x, short y) {}
    }

    public WindowManager(ScreenInfo screenInfo, DrawableManager drawableManager) {
        this.drawableManager = drawableManager;
        int id = IDGenerator.generate();
        Drawable drawable = drawableManager.createDrawable(id, screenInfo.width, screenInfo.height, drawableManager.getVisual());
        rootWindow = new Window(id, drawable, 0, 0, screenInfo.width, screenInfo.height, null);
        rootWindow.attributes.setMapped(true);
        windows.put(id, rootWindow);
    }

    public Window getWindow(int id) {
        return windows.get(id);
    }

    public Window findWindowWithProcessId(int processId) {
        for (int i = 0; i < windows.size(); i++) {
            Window window = windows.valueAt(i);
            if (window != null && window.getProcessId() == processId) return window;
        }
        return null;
    }

    public Window findWindowByProcessName(String exeName) {
        if (exeName == null) return null;
        String exeBase = exeName.toLowerCase().replace(".exe", "");
        for (int i = 0; i < windows.size(); i++) {
            Window window = windows.valueAt(i);
            if (window == null) continue;
            String className = window.getClassName().toLowerCase();
            if (!className.isEmpty() && className.contains(exeBase)) return window;
        }
        return null;
    }

    public void destroyWindow(int id) {
        Window window = getWindow(id);
        if (window != null && rootWindow.id != id) {
            unmapWindow(window);
            removeAllSubwindowsAndWindow(window);
            triggerOnDestroyWindow(window);
        }
    }

    private void removeAllSubwindowsAndWindow(Window window) {
        List<Window> children = new ArrayList<>(window.getChildren());
        for (Window child : children) removeAllSubwindowsAndWindow(child);

        Window parent = window.getParent();
        window.sendEvent(Event.STRUCTURE_NOTIFY, new DestroyNotify(window, window));
        parent.sendEvent(Event.SUBSTRUCTURE_NOTIFY, new DestroyNotify(parent, window));
        windows.remove(window.id);
        window.attributes.releaseBackgroundTile();
        if (window.isInputOutput()) drawableManager.removeDrawable(window.getContent().id);
        triggerOnFreeResourceListener(window);
        if (window == focusedWindow) revertFocus();
        focusHistory.remove(window);
        parent.removeChild(window);
    }

    public void mapWindow(Window window) {
        mapWindow(window, null);
    }

    /** @param requester the client that asked for the mapping, or null; a window manager's own request is not redirected to itself */
    public void mapWindow(Window window, XClient requester) {
        if (!window.attributes.isMapped()) {
            Window parent = window.getParent();
            boolean redirected = desktopSession && requester != null
                    ? parent.hasEventListenerForOthers(Event.SUBSTRUCTURE_REDIRECT, requester)
                    : parent.hasEventListenerFor(Event.SUBSTRUCTURE_REDIRECT);
            if (!redirected || window.attributes.isOverrideRedirect()) {
                window.attributes.setMapped(true);
                window.sendEvent(Event.STRUCTURE_NOTIFY, new MapNotify(window, window));
                parent.sendEvent(Event.SUBSTRUCTURE_NOTIFY, new MapNotify(parent, window));
                window.sendEvent(Event.EXPOSURE, new Expose(window));
                triggerOnMapWindow(window);
            }
            else parent.sendEvent(Event.SUBSTRUCTURE_REDIRECT, new MapRequest(parent, window));
        }
    }

    public void unmapWindow(Window window) {
        if (rootWindow.id != window.id && window.attributes.isMapped()) {
            window.attributes.setMapped(false);
            Window parent = window.getParent();
            window.sendEvent(Event.STRUCTURE_NOTIFY, new UnmapNotify(window, window));
            parent.sendEvent(Event.SUBSTRUCTURE_NOTIFY, new UnmapNotify(parent, window));
            if (window == focusedWindow) revertFocus();
            triggerOnUnmapWindow(window);
        }
    }

    public Window getFocusedWindow() {
        return focusedWindow;
    }

    public void revertFocus() {
        Window target = null;
        switch (focusRevertTo) {
            case NONE:
                break;
            case POINTER_ROOT:
                target = rootWindow;
                break;
            case PARENT:
                if (focusedWindow != null) target = focusedWindow.getParent();
                break;
        }
        setFocus(target, focusRevertTo);
    }

    public interface OnFocusChangeListener {
        void onFocusChanged(Window oldFocus, Window newFocus);
    }

    private OnFocusChangeListener focusChangeListener;

    public void setOnFocusChangeListener(OnFocusChangeListener listener) {
        this.focusChangeListener = listener;
    }

    public void setFocus(Window focusedWindow, FocusRevertTo focusRevertTo) {
        Window game = viewableProtectedGame();
        if (game != null && (!isGameFamily(focusedWindow)
                || focusedWindow.getMapState() != Window.MapState.VIEWABLE)) {
            android.util.Log.i("GameFocus", "Keeping game=" + game.id + " requested="
                    + (focusedWindow == null ? 0 : focusedWindow.id));
            focusedWindow = isGameFamily(this.focusedWindow)
                    && this.focusedWindow.getMapState() == Window.MapState.VIEWABLE
                    ? this.focusedWindow : protectedGameWindow;
            focusRevertTo = FocusRevertTo.POINTER_ROOT;
        }
        Window oldFocus = this.focusedWindow;
        this.focusedWindow = focusedWindow;
        this.focusRevertTo = focusRevertTo;
        if (focusedWindow != null && focusedWindow != rootWindow) {
            focusHistory.remove(focusedWindow);
            focusHistory.add(focusedWindow);
        }
        if (oldFocus != focusedWindow && focusChangeListener != null) focusChangeListener.onFocusChanged(oldFocus, focusedWindow);
    }

    private Window topLevel(Window window) {
        if (window == null || window == rootWindow) return null;
        while (window.getParent() != null && window.getParent() != rootWindow) window = window.getParent();
        return window.getParent() == rootWindow ? window : null;
    }

    private Window viewableProtectedGame() {
        if (desktopSession || protectedGameWindow == null
                || getWindow(protectedGameWindow.id) != protectedGameWindow
                || protectedGameWindow.getMapState() != Window.MapState.VIEWABLE) return null;
        return topLevel(protectedGameWindow);
    }

    private boolean isGameFamily(Window window) {
        Window top = topLevel(window);
        Window game = topLevel(protectedGameWindow);
        if (top == null || game == null || top.isNonActivatingWindow()
                || window.isNonActivatingWindow()) return false;
        if (top == game) return true;
        if (protectedGameWindow.originClient != null && top.originClient == protectedGameWindow.originClient) return true;
        if (protectedGameWindow.getProcessId() > 0 && top.getProcessId() == protectedGameWindow.getProcessId()) return true;
        Window transientWindow = top;
        for (int i = 0; i < 16; i++) {
            Property transientFor = transientWindow.getProperty(Atom.getId("WM_TRANSIENT_FOR"));
            if (transientFor == null || transientFor.format != Property.Format.INT_ARRAY
                    || transientFor.data.capacity() < 4) return false;
            transientWindow = getWindow(transientFor.getInt(0));
            if (transientWindow == game || transientWindow == protectedGameWindow) return true;
            if (transientWindow == null || transientWindow == rootWindow) return false;
        }
        return false;
    }

    /** Called only for a native Linux application's accepted direct-rendering window. */
    public void protectGameWindow(Window renderingWindow) {
        if (desktopSession || viewableProtectedGame() != null) return;
        Window game = topLevel(renderingWindow);
        if (game == null || !game.acceptsAutomaticFocus()) return;
        String className = game.getClassName().toLowerCase(java.util.Locale.ROOT);
        if (className.isEmpty() || (className.contains("steam") && !className.contains("steam_app_"))) return;
        protectedGameWindow = game;
        android.util.Log.i("GameFocus", "Protecting game=" + game.id);
        restoreGameFocus();
    }

    public void restoreGameFocus() {
        Window game = viewableProtectedGame();
        if (game == null) return;
        Window target = isGameFamily(focusedWindow) && focusedWindow.getMapState() == Window.MapState.VIEWABLE
                ? focusedWindow : protectedGameWindow;
        setFocus(target, FocusRevertTo.POINTER_ROOT);
        if (keepGameWindowsAbove())
            triggerOnChangeWindowZOrder(Window.StackMode.ABOVE, topLevel(target), null);
    }

    private boolean keepGameWindowsAbove() {
        Window game = viewableProtectedGame();
        if (game == null) return false;
        List<Window> children = new ArrayList<>(rootWindow.getChildren());
        rootWindow.moveChildAbove(game, null);
        for (Window child : children) {
            if (child != game && isGameFamily(child)) rootWindow.moveChildAbove(child, null);
        }
        return !children.equals(rootWindow.getChildren());
    }

    /** The most recently focused window that can still take the focus, other than the focused one; or null. */
    public Window getPreviouslyFocusedViewableWindow() {
        for (int i = focusHistory.size() - 1; i >= 0; i--) {
            Window window = focusHistory.get(i);
            if (window != focusedWindow && window.getMapState() == Window.MapState.VIEWABLE) return window;
        }
        return null;
    }

    public FocusRevertTo getFocusRevertTo() {
        return focusRevertTo;
    }

    public Window createWindow(int id, Window parent, short x, short y, short width, short height, WindowAttributes.WindowClass windowClass, Visual visual, byte depth, XClient client) throws XRequestError {
        if (windows.indexOfKey(id) >= 0) throw new BadIdChoice(id);

        boolean isInputOutput = false;
        switch (windowClass) {
            case COPY_FROM_PARENT:
                depth = (depth != 0 || !parent.isInputOutput()) ? depth : parent.getContent().visual.depth;
                isInputOutput = parent.isInputOutput();
                break;
            case INPUT_OUTPUT:
                if (parent.isInputOutput()) {
                    depth = depth == 0 ? parent.getContent().visual.depth : depth;
                    isInputOutput = true;
                } else throw new BadMatch();
                break;
            case INPUT_ONLY:
                isInputOutput = false;
                break;
        }

        if (isInputOutput) {
            visual = visual == null ? parent.getContent().visual : visual;
            // The screen has one visual, of depth 32 (its alpha byte is not used). A client that wants a window without alpha asks
            // for depth 24: Chromium's offscreen GLX window (Feral's Shadow of the Tomb Raider) gets BadMatch otherwise and its
            // GPU process cannot start. The depth-24 pixmap format is already advertised; the window takes the 32-bit visual.
            boolean noAlpha = depth == 24 && visual.depth == 32;
            if (depth != visual.depth && !noAlpha) throw new BadMatch();
        }

        Drawable drawable = null;
        if (isInputOutput) {
            drawable = drawableManager.createDrawable(id, width, height, visual);
            if (drawable == null) throw new BadIdChoice(id);
        }

        final Window window = new Window(id, drawable, x, y, width, height, client);
        window.attributes.setWindowClass(windowClass);
        if (drawable != null) drawable.setOnDrawListener(() -> triggerOnUpdateWindowContent(window));
        windows.put(id, window);
        parent.addChild(window);
        triggerOnCreateResourceListener(window);
        triggerOnCreateWindow(window, parent);
        return window;
    }

    /** The screen changed size (RandR): the root window follows, with a new picture, and its listeners are told. */
    public void resizeRootWindow(short width, short height) {
        if (rootWindow.getWidth() == width && rootWindow.getHeight() == height) return;
        changeWindowGeometry(rootWindow, (short)0, (short)0, width, height);
        rootWindow.getContent().fillColor(0xff000000);
        rootWindow.sendEvent(Event.STRUCTURE_NOTIFY, new ConfigureNotify(rootWindow, rootWindow, null, 0, 0, width, height, 0, false));
    }

    private void changeWindowGeometry(Window window, short x, short y, short width, short height) {
        boolean resized = window.getWidth() != width || window.getHeight() != height;
        if (resized && window.hasEventListenerFor(Event.RESIZE_REDIRECT)) {
            window.sendEvent(Event.SUBSTRUCTURE_REDIRECT, new ResizeRequest(window, width, height));
            width = window.getWidth();
            height = window.getHeight();
            resized = false;
        }

        if (resized && window.isInputOutput()) {
            Drawable oldContent = window.getContent();
            boolean wasOffscreen = oldContent.isOffscreen();
            drawableManager.removeDrawable(oldContent.id);
            Drawable newContent = drawableManager.createDrawable(oldContent.id, width, height, oldContent.visual);
            if (wasOffscreen) newContent.setOffscreen(wasOffscreen);
            newContent.setOnDrawListener(() -> triggerOnUpdateWindowContent(window));
            window.setContent(newContent);
        }

        if (resized || window.getX() != x || window.getY() != y) {
            window.setX(x);
            window.setY(y);
            window.setWidth(width);
            window.setHeight(height);
            triggerOnUpdateWindowGeometry(window, resized);
        }

        if (resized && window.isInputOutput() && window.attributes.isMapped()) {
            window.sendEvent(new Expose(window));
        }
    }

    /** Moves and resizes a window as a window manager does, and tells its program. */
    void placeWindow(Window window, short x, short y, short width, short height) {
        changeWindowGeometry(window, x, y, width, height);
        Window previousSibling = window.previousSibling();
        boolean overrideRedirect = window.attributes.isOverrideRedirect();
        window.sendEvent(Event.STRUCTURE_NOTIFY, new ConfigureNotify(window, window, previousSibling, x, y, width, height, window.getBorderWidth(), overrideRedirect));
        rootWindow.sendEvent(Event.SUBSTRUCTURE_NOTIFY, new ConfigureNotify(rootWindow, window, previousSibling, x, y, width, height, window.getBorderWidth(), overrideRedirect));
    }

    private void changeWindowZOrder(Window.StackMode stackMode, Window window, Window sibling) {
        Window parent = window.getParent();
        switch (stackMode) {
            case ABOVE:
                parent.moveChildAbove(window, sibling);
                break;
            case BELOW:
                parent.moveChildBelow(window, sibling);
                break;
        }
        keepGameWindowsAbove();
        triggerOnChangeWindowZOrder(stackMode, window, sibling);
    }

    public void configureWindow(Window window, Bitmask valueMask, XInputStream inputStream) {
        configureWindow(window, valueMask, inputStream, null);
    }

    /** @param requester the client that asked, or null; a window manager's own request is not redirected to itself */
    public void configureWindow(Window window, Bitmask valueMask, XInputStream inputStream, XClient requester) {
        short x = window.getX();
        short y = window.getY();
        short width = window.getWidth();
        short height = window.getHeight();
        short borderWidth = window.getBorderWidth();
        Window sibling = null;
        Window.StackMode stackMode = null;

        for (int index : valueMask) {
            switch (index) {
                case Window.FLAG_X:
                    x = (short)inputStream.readInt();
                    break;
                case Window.FLAG_Y:
                    y = (short)inputStream.readInt();
                    break;
                case Window.FLAG_WIDTH:
                    width = (short)inputStream.readInt();
                    break;
                case Window.FLAG_HEIGHT:
                    height = (short)inputStream.readInt();
                    break;
                case Window.FLAG_BORDER_WIDTH:
                    borderWidth = (short)inputStream.readInt();
                    break;
                case Window.FLAG_SIBLING:
                    sibling = getWindow(inputStream.readInt());
                    break;
                case Window.FLAG_STACK_MODE:
                    stackMode = Window.StackMode.values()[inputStream.readInt()];
                    break;
            }
        }

        Window parent = window.getParent();
        boolean overrideRedirect = window.attributes.isOverrideRedirect();
        boolean redirected = desktopSession && requester != null
                ? parent.hasEventListenerForOthers(Event.SUBSTRUCTURE_REDIRECT, requester)
                : parent.hasEventListenerFor(Event.SUBSTRUCTURE_REDIRECT);
        if (!redirected || overrideRedirect) {
            boolean moved = x != window.getX() || y != window.getY() || width != window.getWidth() || height != window.getHeight()
                    || borderWidth != window.getBorderWidth();
            Window stackedBefore = window.previousSibling();
            changeWindowGeometry(window, x, y, width, height);

            window.setBorderWidth(borderWidth);
            if (stackMode != null) changeWindowZOrder(stackMode, window, sibling);

            Window previousSibling = window.previousSibling();
            // A desktop's window manager reconfigures windows in answer to being told they changed: telling it about no change
            // sends it round in circles.
            if (desktopSession && !moved && previousSibling == stackedBefore) return;
            window.sendEvent(Event.STRUCTURE_NOTIFY, new ConfigureNotify(window, window, previousSibling, x, y, width, height, borderWidth, overrideRedirect));
            parent.sendEvent(Event.SUBSTRUCTURE_NOTIFY, new ConfigureNotify(parent, window, previousSibling, x, y, width, height, borderWidth, overrideRedirect));
        }
        else parent.sendEvent(Event.SUBSTRUCTURE_REDIRECT, new ConfigureRequest(parent, window, window.previousSibling(), x, y, width, height, borderWidth, stackMode, valueMask));
    }

    public void reparentWindow(Window window, Window newParent, short x, short y) {
        Window oldParent = window.getParent();
        if (oldParent != null) oldParent.removeChild(window);
        newParent.addChild(window);
        window.setX(x);
        window.setY(y);
       
        window.sendEvent(Event.STRUCTURE_NOTIFY, new ReparentNotify(window, window, newParent, x, y));
        if (oldParent != null) oldParent.sendEvent(Event.SUBSTRUCTURE_NOTIFY, new ReparentNotify(oldParent, window, newParent, x, y));
        newParent.sendEvent(Event.SUBSTRUCTURE_NOTIFY, new ReparentNotify(newParent, window, newParent, x, y));
        
        triggerOnReparentWindow(window, newParent, x, y);
    }

    public Window findPointWindow(short rootX, short rootY) {
        return findPointWindow(rootWindow, rootX, rootY);
    }

    private Window findPointWindow(Window window, short rootX, short rootY) {
        if (!(window.attributes.isMapped() && window.containsPoint(rootX, rootY))) return null;
        Window child = window.getChildByCoords(rootX, rootY);
        return child != null ? findPointWindow(child, rootX, rootY) : window;
    }

    public void addOnWindowModificationListener(OnWindowModificationListener onWindowModificationListener) {
        onWindowModificationListeners.add(onWindowModificationListener);
    }

    public void removeOnWindowModificationListener(OnWindowModificationListener onWindowModificationListener) {
        onWindowModificationListeners.remove(onWindowModificationListener);
    }

    private void triggerOnMapWindow(Window window) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onMapWindow(window);
        }
        restoreGameFocus();
    }

    private void triggerOnUnmapWindow(Window window) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onUnmapWindow(window);
        }
    }

    public void triggerOnDestroyWindow(Window window) {
    	for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
        	onWindowModificationListeners.get(i).onDestroyWindow(window);
        }
    }
    
    public void triggerOnCreateWindow(Window window, Window parent) {
    	for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
        	onWindowModificationListeners.get(i).onCreateWindow(window, parent);
        }
    }

    private void triggerOnChangeWindowZOrder(Window.StackMode stackMode, Window window, Window sibling) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onChangeWindowZOrder(stackMode, window, sibling);
        }
    }

    public void triggerOnUpdateWindowContent(Window window) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onUpdateWindowContent(window);
        }
    }
    
    public void triggerOnUpdateWindowContentDirect(Window window, Drawable drawable) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onUpdateWindowContentDirect(window, drawable);
        }
    }

    protected void triggerOnUpdateWindowGeometry(Window window, boolean resized) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onUpdateWindowGeometry(window, resized);
        }
    }

    public void triggerOnUpdateWindowAttributes(Window window, Bitmask mask) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onUpdateWindowAttributes(window, mask);
        }
    }

    public void triggerOnModifyWindowProperty(Window window, Property property) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onModifyWindowProperty(window, property);
        }
        restoreGameFocus();
    }

    public void triggerOnReparentWindow(Window window, Window newParent, short x, short y) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onReparentWindow(window, newParent, x, y);
        }
        restoreGameFocus();
    }
}
