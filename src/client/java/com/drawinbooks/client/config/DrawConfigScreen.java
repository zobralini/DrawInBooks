package com.drawinbooks.client.config;

import java.util.ArrayList;
import java.util.List;

import com.drawinbooks.client.draw.InkColor;
import com.drawinbooks.client.draw.Tool;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The settings screen, reachable from the settings icon on the book toolbar
 * or with Ctrl-G while a book is open.
 *
 * <p>Toggles are plain buttons that cycle their own value rather than vanilla's
 * option widgets - fewer moving parts, and identical on every 26.x build - while
 * the brush sizes use sliders, since showing a whole small range at a glance is
 * exactly what a slider is for. Changes are written to disk as they are made,
 * so closing the screen any way at all keeps them.
 *
 * <p>The whole page scrolls when it does not fit. It often does not: this
 * screen inherits the book's enlarged GUI scale, which is the entire reason the
 * book is readable to draw in, and at that scale nine rows plus a Done button
 * are taller than a short window. Rows are simply moved rather than clipped,
 * which is enough for a list this size and needs no scroll container.
 */
public final class DrawConfigScreen extends Screen {
	private static final int ROW_HEIGHT = 24;
	private static final int WIDTH = 220;

	/** Room above the first row for the title, and below the last for the hint. */
	private static final int TOP_PADDING = 24;
	private static final int BOTTOM_PADDING = 32;

	/** Pixels per notch of the wheel. */
	private static final int SCROLL_STEP = ROW_HEIGHT;

	private final Screen parent;
	private final DrawConfig config = DrawConfig.get();

	private int nextRow;

	/** Every row, with the y it would have if nothing were scrolled. */
	private final List<AbstractWidget> rows = new ArrayList<>();
	private final List<Integer> rowTops = new ArrayList<>();

	private int scroll;
	private int maxScroll;

	public DrawConfigScreen(Screen parent) {
		super(Component.literal("Draw In Books"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		this.nextRow = 0;
		this.rows.clear();
		this.rowTops.clear();

		int x = this.width / 2 - WIDTH / 2;
		int top = TOP_PADDING;

		addToggle(x, top, "Scale up book GUI",
				() -> this.config.scaleUpBookGui,
				value -> this.config.scaleUpBookGui = value);

		addToggle(x, top, "Show editing tools",
				() -> this.config.showEditingTools,
				value -> this.config.showEditingTools = value);

		addToggle(x, top, "Hide tools where they can't save",
				() -> this.config.hideToolsWithoutServerSupport,
				value -> this.config.hideToolsWithoutServerSupport = value);

		addToggle(x, top, "Show drawings while writing",
				() -> this.config.showDrawingsInTextMode,
				value -> this.config.showDrawingsInTextMode = value);

		addCycle(x, top, "Toolbar side",
				() -> this.config.toolbarOnRight ? "Right" : "Left",
				() -> this.config.toolbarOnRight = !this.config.toolbarOnRight);

		addCycle(x, top, "Default ink",
				() -> name(this.config.defaultColor()),
				() -> this.config.defaultColorIndex = this.config.defaultColor().next().ordinal());

		addSlider(x, top, "Pen size", Tool.PEN, this.config.penSize,
				value -> this.config.penSize = value);

		addSlider(x, top, "Eraser size", Tool.ERASER, this.config.eraserSize,
				value -> this.config.eraserSize = value);

		addToggle(x, top, "Debug: show item size",
				() -> this.config.debugItemSize,
				value -> this.config.debugItemSize = value);

		add(Button.builder(
				Component.literal("Done"),
				button -> onClose())
				.bounds(this.width / 2 - 50, top + (this.nextRow + 1) * ROW_HEIGHT, 100, 20).build());

		// Centred when it fits, top-anchored and scrollable when it does not.
		// Rows are laid out from a fixed top first, then moved, because the
		// height they occupy is only known once they exist.
		int needed = TOP_PADDING + (contentBottom() - contentTop()) + BOTTOM_PADDING;

		if (needed <= this.height) {
			this.maxScroll = 0;
			shiftRows((this.height - needed) / 2);
		} else {
			this.maxScroll = needed - this.height;
		}

		applyScroll();
	}

	private void shiftRows(int by) {
		if (by <= 0) {
			return;
		}

		for (int i = 0; i < this.rowTops.size(); i++) {
			this.rowTops.set(i, this.rowTops.get(i) + by);
		}
	}

	/** Top of the first row, before scrolling. */
	private int contentTop() {
		return this.rowTops.isEmpty() ? TOP_PADDING : this.rowTops.get(0);
	}

	/** Bottom of the last row, before scrolling. */
	private int contentBottom() {
		return this.rowTops.isEmpty()
				? TOP_PADDING
				: this.rowTops.get(this.rowTops.size() - 1) + ROW_HEIGHT;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (this.maxScroll > 0 && scrollY != 0) {
			this.scroll = Math.clamp(this.scroll - (int) Math.signum(scrollY) * SCROLL_STEP, 0, this.maxScroll);
			applyScroll();
			return true;
		}

		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	/** Moves every row to its unscrolled position minus the current offset. */
	private void applyScroll() {
		this.scroll = Math.clamp(this.scroll, 0, this.maxScroll);

		for (int i = 0; i < this.rows.size(); i++) {
			this.rows.get(i).setY(this.rowTops.get(i) - this.scroll);
		}
	}

	private int takeRow(int top) {
		return top + this.nextRow++ * ROW_HEIGHT;
	}

	/** Adds a widget and remembers where it sits when nothing is scrolled. */
	private void add(AbstractWidget widget) {
		this.rows.add(addRenderableWidget(widget));
		this.rowTops.add(widget.getY());
	}

	private void addToggle(int x, int top, String label, BooleanGetter getter, BooleanSetter setter) {
		addCycle(x, top, label,
				() -> getter.get() ? "Yes" : "No",
				() -> setter.set(!getter.get()));
	}

	private void addCycle(int x, int top, String label, ValueText value, Runnable onClick) {
		add(Button.builder(
				Component.literal(label + ": " + value.get()),
				button -> {
					onClick.run();
					button.setMessage(Component.literal(label + ": " + value.get()));
					this.config.save();
				}).bounds(x, takeRow(top), WIDTH, 20).build());
	}

	private void addSlider(int x, int top, String label, Tool tool, int initial, IntSetter setter) {
		add(new IntSlider(
				x, takeRow(top), WIDTH, 20,
				label, tool.minSize(), tool.maxSize(), initial,
				value -> {
					setter.set(value);
					this.config.save();
				}));
	}

	private static String name(InkColor color) {
		String lower = color.name().toLowerCase(java.util.Locale.ROOT);
		return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);

		// The title and the hint scroll with the rows, since they belong to the
		// same page rather than to the window.
		graphics.text(this.font, this.title,
				this.width / 2 - this.font.width(this.title) / 2, contentTop() - 16 - this.scroll,
				0xFFFFFFFF, true);

		Component hint = Component.literal("Brush sizes are also adjustable in the book with Ctrl and Alt")
				.withStyle(ChatFormatting.DARK_GRAY);

		graphics.text(this.font, hint,
				this.width / 2 - this.font.width(hint) / 2,
				contentBottom() + 8 - this.scroll,
				0xFFFFFFFF, false);
	}

	@Override
	public void onClose() {
		this.config.save();

		// Back to the book, not to the world - this screen is opened from it.
		this.minecraft.gui.setScreen(this.parent);
	}

	@FunctionalInterface
	private interface ValueText {
		String get();
	}

	@FunctionalInterface
	private interface BooleanGetter {
		boolean get();
	}

	@FunctionalInterface
	private interface BooleanSetter {
		void set(boolean value);
	}

	@FunctionalInterface
	private interface IntSetter {
		void set(int value);
	}
}
