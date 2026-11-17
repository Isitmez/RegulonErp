package com.regulon.desktop;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javafx.animation.Animation;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.beans.property.DoubleProperty;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.css.StyleOrigin;
import javafx.css.StyleableProperty;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.util.Duration;

/**
 * Entrance animation of the application shell right after sign-in.
 * CONTRACT (used by RegulonDesktop.openShell) — keep this signature:
 *   static void play(Region sidebar, Region topbar, BorderPane workArea)
 *     sidebar  - left navigation column (already in the scene)
 *     topbar   - top bar of the work area (already in the scene)
 *     workArea - BorderPane whose CENTER is (now or a moment later) a ScrollPane (style class "workspace")
 *                wrapping the page VBox; the page's cards are added to that VBox asynchronously
 *                after data loads (typically within ~1 s).
 * Must leave every node at its natural state (opacity 1, no translate/scale) when done, and must not
 * interfere with later page navigations (only the first page after sign-in is animated).
 *
 * Motion: the frame settles in (sidebar slides in from the left, its items cascade, the top bar drops in),
 * then the page content staggers in - each block fades up 14 px with a strong ease-out. Rows of cards
 * (plain HBoxes holding several cards) stagger their cards individually. Only opacity and translate are
 * animated. Timing starts at the first layout pulse after a node appears, so the cost of the first
 * CSS/layout pass never eats the start of an animation. Opt-out: -Dregulon.skipIntro=true or
 * REGULON_SKIP_INTRO=1|true.
 */
final class ShellEntrance {
    private static final Interpolator EASE = Interpolator.SPLINE(0.22, 1, 0.36, 1);

    // Frame (ms, relative to the first rendered pulse)
    private static final double SIDEBAR_MS = 420, SIDEBAR_DX = -24;
    private static final double NAV_START_MS = 80, NAV_STEP_MS = 20, NAV_LAST_START_MS = 400, NAV_MS = 300, NAV_DX = -8;
    private static final double TOPBAR_START_MS = 60, TOPBAR_MS = 360, TOPBAR_DY = -10;
    // Page content
    private double CONTENT_START_MS = 140, CONTENT_MS = 420, CONTENT_DY = 14;
    private double BLOCK_STEP_MS = 55, CARD_STEP_MS = 40, MAX_WAIT_MS = 520;
    /** Children reaching the page later than this after play() appear without animation. */
    private static final Duration WINDOW = Duration.millis(2500);

    private final Region sidebar, topbar;
    private final BorderPane workArea;
    private final Scene scene;

    private final List<Runnable> frameStart = new ArrayList<>();
    private final List<List<Node>> pending = new ArrayList<>();          // content items waiting for the next pulse
    private final Set<Node> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<Node, Animation> contentAnimations = new IdentityHashMap<>();
    private final Map<Node, StyleOrigin[]> origins = new IdentityHashMap<>();

    private long t0 = -1;                 // nanoTime of the first flush
    private double nextSlot;
    private Node pageHolder;              // workArea center that holds the animated page
    private Pane page;                    // page container whose children are being watched
    private boolean listening;
    private PauseTransition window;

    private final Runnable postLayout = this::flush;
    private final ChangeListener<Node> centerListener = (obs, old, center) -> onCenter(center);
    private final ListChangeListener<Node> childListener = change -> {
        while (change.next()) if (change.wasAdded()) for (Node node : change.getAddedSubList()) enqueue(node);
    };

    private ShellEntrance(Region sidebar, Region topbar, BorderPane workArea) {
        this.sidebar = sidebar; this.topbar = topbar; this.workArea = workArea;
        Scene s = workArea != null ? workArea.getScene() : null;
        if (s == null && sidebar != null) s = sidebar.getScene();
        this.scene = s;
    }

    static void play(Region sidebar, Region topbar, BorderPane workArea) {
        if (skipIntro()) return;
        new ShellEntrance(sidebar, topbar, workArea).start();
    }

    /**
     * Page-to-page transition: only the page content of {@code workArea}'s current center staggers in, with a
     * snappier timing than the sign-in entrance. Call right after the new page was set as the center.
     */
    static void page(BorderPane workArea) {
        if (skipIntro()) return;
        var entrance = new ShellEntrance(null, null, workArea);
        entrance.CONTENT_START_MS = 0; entrance.CONTENT_MS = 380; entrance.CONTENT_DY = 18;
        entrance.BLOCK_STEP_MS = 45; entrance.CARD_STEP_MS = 35; entrance.MAX_WAIT_MS = 360;
        entrance.start();
    }

    private static boolean skipIntro() {
        String env = System.getenv().getOrDefault("REGULON_SKIP_INTRO", "").strip();
        return Boolean.getBoolean("regulon.skipIntro") || env.equals("1") || env.equalsIgnoreCase("true");
    }

    private void start() {
        nextSlot = CONTENT_START_MS;
        prepareFrame();
        if (workArea != null) {
            listening = true;
            if (scene != null) scene.addPostLayoutPulseListener(postLayout);
            workArea.centerProperty().addListener(centerListener);
            onCenter(workArea.getCenter());
            window = new PauseTransition(WINDOW);
            window.setOnFinished(e -> detach());
            window.play();
        }
        if (scene == null) flush();
    }

    // ---------------------------------------------------------------- frame

    private void prepareFrame() {
        if (sidebar != null) {
            hide(sidebar, SIDEBAR_DX, 0);
            var items = navItems();
            for (Node item : items) hide(item, NAV_DX, 0);
            frameStart.add(() -> {
                animate(sidebar, 0, SIDEBAR_MS);
                for (int i = 0; i < items.size(); i++)
                    animate(items.get(i), Math.min(NAV_START_MS + i * NAV_STEP_MS, NAV_LAST_START_MS), NAV_MS);
            });
        }
        if (topbar != null) {
            hide(topbar, 0, TOPBAR_DY);
            frameStart.add(() -> animate(topbar, TOPBAR_START_MS, TOPBAR_MS));
        }
    }

    /** Direct sidebar children, with the scrolling navigation list expanded into its individual entries. */
    private List<Node> navItems() {
        var items = new ArrayList<Node>();
        if (!(sidebar instanceof Pane pane)) return items;
        for (Node child : pane.getChildren()) {
            if (!child.isVisible()) continue;
            if (child instanceof ScrollPane scroll && scroll.getContent() instanceof NavIndicator rail) {
                items.add(rail.pill());
                for (Node entry : rail.items().getChildren()) if (entry.isVisible()) items.add(entry);
            } else if (child instanceof ScrollPane scroll && scroll.getContent() instanceof Pane list) {
                for (Node entry : list.getChildren()) if (entry.isVisible()) items.add(entry);
            } else items.add(child);
        }
        return items;
    }

    // ---------------------------------------------------------------- page content

    private void onCenter(Node center) {
        if (!listening) return;
        if (pageHolder == null) {
            if (center == null) return;
            pageHolder = center;
            Node root = center instanceof ScrollPane scroll ? scroll.getContent() : center;
            if (root instanceof Pane pane) {
                page = pane;
                for (Node child : List.copyOf(pane.getChildren())) enqueue(child);
                pane.getChildren().addListener(childListener);
            } else if (root != null) enqueue(root);
        } else if (center != pageHolder) {
            // The user navigated away (page() replaced the center): stop, and leave the old page settled.
            detach();
            for (var parts : pending) for (Node node : parts) settle(node);
            pending.clear();
            for (var entry : List.copyOf(contentAnimations.entrySet())) { entry.getValue().stop(); settle(entry.getKey()); }
            contentAnimations.clear();
        }
    }

    /** Hides a newly arrived page child synchronously (before it is ever rendered) and queues it. */
    private void enqueue(Node node) {
        if (!listening || node == null || !seen.add(node) || !node.isVisible()) return;
        List<Node> parts = cardsOf(node);
        for (Node part : parts) hide(part, 0, CONTENT_DY);
        pending.add(parts);
        if (scene == null && t0 >= 0) flush();
    }

    /** A plain (unstyled) HBox holding several cards staggers its cards; anything else moves as one block. */
    private static List<Node> cardsOf(Node node) {
        if (node instanceof HBox row && row.getStyleClass().isEmpty()) {
            var cards = row.getChildren().stream().filter(Node::isVisible).toList();
            if (cards.size() >= 2) return cards;
        }
        return List.of(node);
    }

    /** Runs after the layout pass of each pulse while active: starts the frame once, then schedules queued page items. */
    private void flush() {
        long now = System.nanoTime();
        if (t0 < 0) {
            t0 = now;
            frameStart.forEach(Runnable::run);
            frameStart.clear();
        }
        if (pending.isEmpty()) return;
        double elapsed = (now - t0) / 1e6;
        for (var parts : pending) {
            double slot = Math.max(elapsed, Math.min(nextSlot, elapsed + MAX_WAIT_MS));
            for (int i = 0; i < parts.size(); i++) {
                Node part = parts.get(i);
                if (page != null && !attached(parts.get(0))) { settle(part); continue; } // removed before it was shown
                contentAnimations.put(part, animate(part, slot - elapsed + i * CARD_STEP_MS, CONTENT_MS));
            }
            nextSlot = slot + BLOCK_STEP_MS + (parts.size() - 1) * CARD_STEP_MS / 2;
        }
        pending.clear();
    }

    private boolean attached(Node item) {
        for (Node n = item; n != null; n = n.getParent()) if (n == page) return true;
        return false;
    }

    private void detach() {
        if (!listening) return;
        if (!pending.isEmpty()) { if (t0 < 0) t0 = System.nanoTime(); flush(); } // never leave queued nodes hidden
        listening = false;
        if (scene != null) scene.removePostLayoutPulseListener(postLayout);
        if (workArea != null) workArea.centerProperty().removeListener(centerListener);
        if (page != null) page.getChildren().removeListener(childListener);
        if (window != null) window.stop();
        seen.clear();
    }

    // ---------------------------------------------------------------- primitives

    private void hide(Node node, double dx, double dy) {
        origins.putIfAbsent(node, new StyleOrigin[] {origin(node.opacityProperty()), origin(node.translateXProperty()), origin(node.translateYProperty())});
        node.setOpacity(0); node.setTranslateX(dx); node.setTranslateY(dy);
    }

    /** Animates a hidden node to its natural state (opacity 1, translate 0) after {@code delayMs}. */
    private Animation animate(Node node, double delayMs, double durationMs) {
        var end = Duration.millis(durationMs);
        var timeline = new Timeline(
                new KeyFrame(Duration.ZERO,
                        new KeyValue(node.opacityProperty(), 0),
                        new KeyValue(node.translateXProperty(), node.getTranslateX()),
                        new KeyValue(node.translateYProperty(), node.getTranslateY())),
                new KeyFrame(end,
                        new KeyValue(node.opacityProperty(), 1, EASE),
                        new KeyValue(node.translateXProperty(), 0, EASE),
                        new KeyValue(node.translateYProperty(), 0, EASE)));
        timeline.setDelay(Duration.millis(Math.max(0, delayMs)));
        // Render the moving node from a cached bitmap: its shadow/effects are not recomputed every frame.
        node.setCache(true); node.setCacheHint(javafx.scene.CacheHint.SPEED);
        timeline.setOnFinished(e -> { settle(node); contentAnimations.remove(node); });
        timeline.play();
        return timeline;
    }

    /** Forces the natural end state and hands the properties back to CSS (as before the animation touched them). */
    private void settle(Node node) {
        node.setCacheHint(javafx.scene.CacheHint.DEFAULT); node.setCache(false);
        StyleOrigin[] o = origins.remove(node);
        if (o == null) o = new StyleOrigin[3];
        restore(node.opacityProperty(), 1, o[0]);
        restore(node.translateXProperty(), 0, o[1]);
        restore(node.translateYProperty(), 0, o[2]);
    }

    @SuppressWarnings("unchecked")
    private static StyleOrigin origin(DoubleProperty property) {
        return property instanceof StyleableProperty<?> styleable ? styleable.getStyleOrigin() : null;
    }

    @SuppressWarnings("unchecked")
    private static void restore(DoubleProperty property, double value, StyleOrigin origin) {
        if (origin != StyleOrigin.USER && property instanceof StyleableProperty<?> styleable)
            ((StyleableProperty<Number>) styleable).applyStyle(origin, value);
        else property.set(value);
    }
}
