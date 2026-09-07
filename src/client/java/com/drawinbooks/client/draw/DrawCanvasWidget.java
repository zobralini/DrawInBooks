package com.drawinbooks.client.draw;

import java.util.function.IntSupplier;

import com.drawinbooks.DrawInBooks;
import com.drawinbooks.client.config.DrawConfig;
import com.drawinbooks.component.PageBitmaps;

import com.mojang.blaze3d.platform.cursor.CursorTypes;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Invisible widget laid over the vanilla page area. It renders the current
 * page's drawing and paints while a mouse button is held.
 *
 * <p><b>Painting is driven per frame, not per click event.</b> The vanilla
 * book screen handles clicks on the page area itself (text cursor placement)
 * and consumes them, so a child widget never reliably sees them. Instead the
 * button state is collected at screen level by {@link CanvasInput} and read
 * here each frame, which sidesteps event-dispatch ordering entirely and gives
 * continuous painting while dragging. Consecutive frames are joined with a
 * Bresenham line so fast strokes don't leave gaps.
 *
 * <p>The widget itself never consumes mouse events; suppressing the vanilla
 * text layer while draw mode is on is handled at screen level in
 * {@code BookEditScreenMixin}.
 */
public final class DrawCanvasWidget extends AbstractWidget {
	/** Faint tint of the brush preview under the cursor. */
	private static final int CURSOR_ALPHA = 0x50000000;

	private final DrawingSession session;
	private final IntSupplier currentPage;

	/** Cached run geometry; rebuilt only when the drawing changes. */
	private final CanvasRenderer.RunCache runCache = new CanvasRenderer.RunCache();

	/** False on reading screens, where the canvas renders but takes no input. */
	private final boolean editable;

	/** True while a stroke that began inside the canvas is still held down. */
	private boolean strokeActive;
	private boolean strokeErasing;
	private int lastPx = -1;
	private int lastPy = -1;

	/** Middle button state, so picking a color fires once per press. */
	private boolean middleHeld;

	/**
	 * Cleared the first time requesting a cursor shape fails, so the attempt is
	 * made once per session rather than once per frame.
	 */
	private static boolean cursorSupported = true;

	public DrawCanvasWidget(int x, int y, DrawingSession session, IntSupplier currentPage) {
		this(x, y, session, currentPage, true);
	}

	public DrawCanvasWidget(int x, int y, DrawingSession session, IntSupplier currentPage, boolean editable) {
		super(x, y, BookLayout.CANVAS_WIDTH, BookLayout.CANVAS_HEIGHT, Component.empty());
		this.session = session;
		this.currentPage = currentPage;
		this.editable = editable;
	}

	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		int px = BookLayout.pixelX(mouseX - getX());
		int py = BookLayout.pixelY(mouseY - getY());
		boolean overCanvas = px >= 0 && py >= 0;

		if (this.editable) {
			handleInput(px, py, overCanvas);
		}

		int page = this.currentPage.getAsInt();

		// On a reading screen there is no text mode, so the drawing always
		// shows. While editing, it shows in draw mode, or in text mode only if
		// the player asked to keep it visible.
		if (!this.editable || this.session.isDrawMode() || DrawConfig.get().showDrawingsInTextMode) {
			this.runCache.render(graphics, getX(), getY(),
					this.session.peekPage(page), page, this.session.revision());
		}

		// Cursor preview in the pen's color, showing exactly which pixels the
		// brush would hit.
		if (this.editable && overCanvas && this.session.isDrawMode()) {
			int size = this.session.brushSize(this.session.tool());
			int before = (size - 1) / 2;
			int after = size / 2;

			graphics.fill(
					getX() + BookLayout.cellX(px - before),
					getY() + BookLayout.cellY(py - before),
					getX() + BookLayout.cellX(px + after + 1),
					getY() + BookLayout.cellY(py + after + 1),
					CURSOR_ALPHA | this.session.inkColor().rgb());
		}
	}

	private void handleInput(int px, int py, boolean overCanvas) {
		// Button state comes from the screen's own press and release events,
		// collected by CanvasInput - see there for why it is not polled.
		boolean left = CanvasInput.isDrawHeld();
		boolean right = CanvasInput.isEraseHeld();
		boolean middle = CanvasInput.isPickHeld();

		// Middle click takes the color under the cursor. On the press edge
		// only: this runs every frame, and holding the button should not keep
		// re-picking as the cursor moves.
		if (middle && !this.middleHeld && overCanvas && this.session.isDrawMode()) {
			pickColor(px, py);
		}

		this.middleHeld = middle;

		if (!left && !right) {
			this.strokeActive = false;
			this.lastPx = -1;
			this.lastPy = -1;
			return;
		}

		if (!this.session.isDrawMode()) {
			return;
		}

		// A stroke may only begin inside the canvas; dragging in from a
		// toolbar button must not start painting.
		if (!this.strokeActive) {
			if (!overCanvas) {
				return;
			}

			this.strokeActive = true;
			// Right button always erases, regardless of the selected tool.
			this.strokeErasing = right && !left;
			// One undo entry per stroke, not per pixel.
			this.session.beginEdit(this.currentPage.getAsInt());
		}

		if (!overCanvas) {
			// Left the canvas mid-stroke: drop the trail so re-entering
			// doesn't draw a line across the page.
			this.lastPx = -1;
			this.lastPy = -1;
			return;
		}

		boolean erasing = this.strokeErasing || this.session.tool() == Tool.ERASER;
		int value = erasing ? PageBitmaps.BLANK : this.session.inkColor().pixelValue();
		int size = this.session.brushSize(erasing ? Tool.ERASER : Tool.PEN);
		int page = this.currentPage.getAsInt();

		if (this.lastPx >= 0) {
			this.session.strokeLine(page, this.lastPx, this.lastPy, px, py, value, size);
		} else {
			this.session.paint(page, px, py, value, size);
		}

		this.lastPx = px;
		this.lastPy = py;
	}

	/**
	 * A crosshair over the page while drawing, instead of the text caret the
	 * edit box underneath asks for.
	 *
	 * <p>A crosshair rather than a hand: the canvas is one bitmap pixel per GUI
	 * pixel, and a crosshair is the one shape that says exactly which pixel is
	 * about to be hit. A pointing hand means "this is clickable", which is not
	 * the question here.
	 *
	 * <p>Both this widget and the text field ask for a cursor, and the request
	 * is a single field on the extractor, so the last writer wins. This canvas
	 * is added to the screen after the text field and therefore draws after it.
	 * In text mode nothing is requested at all, so the caret comes back on its
	 * own.
	 */
	@Override
	protected void handleCursor(GuiGraphicsExtractor graphics) {
		if (this.editable && this.session.isDrawMode() && requestCrosshair(graphics)) {
			return;
		}

		super.handleCursor(graphics);
	}

	/**
	 * @return whether the cursor was actually changed; false once the version
	 *         has shown it has no such API, after which the caret is simply
	 *         left alone rather than the game being taken down over a cursor
	 */
	private static boolean requestCrosshair(GuiGraphicsExtractor graphics) {
		if (!cursorSupported) {
			return false;
		}

		try {
			graphics.requestCursor(CursorTypes.CROSSHAIR);
			return true;
		} catch (Throwable unavailable) {
			cursorSupported = false;
			DrawInBooks.LOGGER.warn(
					"This Minecraft version does not let a widget request a cursor shape, so the text caret "
							+ "stays while drawing: {}", unavailable.toString());
			return false;
		}
	}

	/**
	 * Switches the pen to the ink already on this pixel. Blank pixels are
	 * ignored rather than treated as "pick the eraser" - the eraser is one
	 * click away and silently swapping tools would be a surprise.
	 */
	private void pickColor(int px, int py) {
		byte[] page = this.session.peekPage(this.currentPage.getAsInt());

		if (page == null) {
			return;
		}

		int value = PageBitmaps.getColor(page, px, py);

		if (value != PageBitmaps.BLANK) {
			this.session.setInkColor(InkColor.byPixelValue(value));
		}
	}

	/** Never consume mouse events - screen-level blocking handles draw mode. */
	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		return false;
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		// Intentionally silent; the canvas has no narration in the MVP.
	}
}
