package com.drawinbooks.client.draw;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import com.drawinbooks.DrawInBooks;

import com.mojang.blaze3d.pipeline.RenderPipeline;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * A button that is just its glyph, drawn with a text shadow.
 *
 * <p>Two looks, from the same class:
 * <ul>
 *   <li><b>Frameless</b> (no texture) - only the glyph, with a faint highlight
 *       while hovered. Used for the tools, so the strip under the book reads as
 *       a row of icons rather than a stack of vanilla button frames.</li>
 *   <li><b>Textured</b> - a background blitted from a two-frame sheet, normal
 *       on top and hovered underneath. Used for the mode toggle, which is the
 *       one control that is always on screen and so wants to look like a
 *       button.</li>
 * </ul>
 *
 * <p>The glyph is drawn on top either way, and is whatever {@code setMessage}
 * was last given, including its style - that is how the color swatch renders in
 * its own color, and why nothing is baked into the texture: the toggle alone
 * alternates between two glyphs, and the tools carry a brush size that changes
 * under the cursor.
 */
public final class IconButton extends AbstractWidget {
	private static final int HOVER_TINT = 0x33FFFFFF;

	/** White with a shadow, which is how a glyph reads over the dark GUI. */
	private static final int LABEL_COLOR = 0xFFFFFFFF;

	/**
	 * Over the parchment background the same white glyph disappears, so a
	 * textured button draws it in a dark brown instead - and without a shadow,
	 * which on dark-on-light text only reads as a smudge.
	 */
	private static final int TEXTURED_LABEL_COLOR = 0xFF2B2118;

	@FunctionalInterface
	public interface OnPress {
		void onPress();
	}

	private final OnPress action;

	/** Background sheet, or null for a frameless button. */
	private final Identifier texture;

	/** Height of one frame in that sheet; the sheet holds two, stacked. */
	private final int frameHeight;

	/**
	 * Cleared the first time drawing a background fails, so the attempt is made
	 * once per session rather than once per frame. Shared by every button,
	 * because the cause is the Minecraft version rather than any one button.
	 */
	private static boolean backgroundSupported = true;

	/** The looked-up pipeline, and whether the lookup has been done. */
	private static RenderPipeline guiTexturePipeline;
	private static boolean pipelineResolved;

	public IconButton(int x, int y, int width, int height, Component message, OnPress action) {
		this(x, y, width, height, message, action, null);
	}

	/**
	 * @param texture a sheet exactly {@code width} wide and {@code 2 * height}
	 *                tall: the normal frame on top, the hovered one below
	 */
	public IconButton(int x, int y, int width, int height, Component message, OnPress action, Identifier texture) {
		super(x, y, width, height, message);
		this.action = action;
		this.texture = texture;
		this.frameHeight = height;
	}

	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		boolean textured = this.texture != null && backgroundSupported && drawBackground(graphics);

		if (!textured && this.isHovered) {
			graphics.fill(getX(), getY(), getX() + this.width, getY() + this.height, HOVER_TINT);
		}

		var font = Minecraft.getInstance().font;
		Component label = getMessage();

		int textX = getX() + (this.width - font.width(label)) / 2;

		// The button is 20 tall and a line is 9, so 11 pixels of slack cannot
		// be split evenly and one has to go above or below. Inside a frame the
		// glyph looks high when it goes below, so textured buttons round the
		// other way. The frameless icons have no frame to sit inside and are
		// left where they are.
		int textY = getY() + (this.height - font.lineHeight + (textured ? 1 : 0)) / 2;

		// The label's own style color wins over this default, which is what
		// lets the color swatch draw itself red / black / blue / green / yellow.
		graphics.text(font, label, textX, textY,
				textured ? TEXTURED_LABEL_COLOR : LABEL_COLOR, !textured);
	}

	/**
	 * Draws the button's background sheet.
	 *
	 * <p>Still wrapped in a catch of {@link Throwable}: the pipeline is found,
	 * but the blit method it is passed to could still move, and linkage errors
	 * are not exceptions a normal {@code catch} would see. A background is
	 * decoration - losing it should cost the button its frame and nothing else.
	 *
	 * @return whether the background was actually drawn
	 */
	private boolean drawBackground(GuiGraphicsExtractor graphics) {
		RenderPipeline pipeline = guiTexturePipeline();

		if (pipeline == null) {
			return false;
		}

		try {
			graphics.blit(pipeline, this.texture,
					getX(), getY(),
					0.0F, this.isHovered ? this.frameHeight : 0.0F,
					this.width, this.height,
					this.width, this.frameHeight * 2);
			return true;
		} catch (Throwable unavailable) {
			backgroundSupported = false;
			DrawInBooks.LOGGER.warn(
					"Drawing a button background failed, so the toolbar will be frameless: {}",
					unavailable.toString());
			return false;
		}
	}

	/**
	 * The pipeline for drawing a plain textured quad in a GUI, <b>looked up by
	 * name at runtime rather than referenced directly</b>.
	 *
	 * <p>Referencing {@code RenderPipelines.GUI_TEXTURED} in bytecode ties the
	 * mod to that exact field: 26.2 has it, 26.3 does not, and the result is a
	 * {@link NoSuchFieldError} the first time a book is opened. The class is
	 * still there in 26.3 - only the field was renamed - so asking it what
	 * fields it actually has finds whatever the pipeline is called now, on this
	 * version and, with luck, on the next one.
	 *
	 * <p>Exact name first, then the shortest remaining candidate, on the
	 * assumption that a plain {@code GUI_TEXTURED_SOMETHING} is a variant of
	 * the plain one and the plain one is what a button background wants.
	 *
	 * @return the pipeline, or null if this version has nothing that looks like
	 *         one, in which case every button is simply frameless
	 */
	private static RenderPipeline guiTexturePipeline() {
		if (pipelineResolved) {
			return guiTexturePipeline;
		}

		pipelineResolved = true;

		try {
			List<String> candidates = new ArrayList<>();
			Field chosen = null;

			for (Field field : RenderPipelines.class.getFields()) {
				if (!Modifier.isStatic(field.getModifiers()) || field.getType() != RenderPipeline.class) {
					continue;
				}

				String name = field.getName();
				candidates.add(name);

				if (!name.contains("GUI") || !name.contains("TEXTURE")) {
					continue;
				}

				if ("GUI_TEXTURED".equals(name)) {
					chosen = field;
					break;
				}

				if (chosen == null || name.length() < chosen.getName().length()) {
					chosen = field;
				}
			}

			if (chosen == null) {
				DrawInBooks.LOGGER.warn(
						"No GUI texture pipeline found on this version, so the toolbar will be frameless. "
								+ "Pipelines this version does have: {}", candidates);
				return null;
			}

			if (!"GUI_TEXTURED".equals(chosen.getName())) {
				DrawInBooks.LOGGER.info(
						"Drawing button backgrounds with RenderPipelines.{}, since GUI_TEXTURED is not present "
								+ "on this version.", chosen.getName());
			}

			guiTexturePipeline = (RenderPipeline) chosen.get(null);
		} catch (Throwable unavailable) {
			DrawInBooks.LOGGER.warn(
					"Could not look up a GUI texture pipeline, so the toolbar will be frameless: {}",
					unavailable.toString());
		}

		return guiTexturePipeline;
	}

	@Override
	public void onClick(MouseButtonEvent event, boolean doubleClick) {
		this.action.onPress();
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		defaultButtonNarrationText(output);
	}
}
