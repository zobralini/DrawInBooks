package com.drawinbooks.client.draw;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.input.MouseButtonEvent;

/**
 * Which mouse buttons are being held over a book screen, and what each of them
 * means.
 *
 * <p>This used to ask {@code MouseHandler.isLeftPressed()} once per frame,
 * which worked on 26.2 and reported nonsense on 26.3 - the right button came
 * back permanently held, so the eraser ran continuously and the pen erased
 * instead of drawing. Rather than guess at what that method means on each
 * version, the state is now built from the press and release events the screen
 * already hands us, which is a Fabric abstraction and says the same thing
 * everywhere.
 *
 * <p><b>Buttons are identified by what they are bound to, not by number.</b>
 * Button numbering is a property of the window library and 26.3 changed
 * libraries. Asking whether an event matches {@code keyAttack} or {@code keyUse}
 * routes the question through Minecraft, which knows its own numbering - and as
 * a side effect a player who has swapped their mouse buttons gets what they
 * expect rather than what the hardware reports.
 */
public final class CanvasInput {
	private static boolean drawHeld;
	private static boolean eraseHeld;
	private static boolean pickHeld;

	private CanvasInput() {
	}

	public static boolean isDrawHeld() {
		return drawHeld;
	}

	public static boolean isEraseHeld() {
		return eraseHeld;
	}

	public static boolean isPickHeld() {
		return pickHeld;
	}

	public static void press(MouseButtonEvent event) {
		set(event, true);
	}

	public static void release(MouseButtonEvent event) {
		set(event, false);
	}

	/**
	 * Forgets everything. Called when a book screen closes, because a button
	 * released after the screen is gone is a release we never see, and a button
	 * stuck down would draw a line across the next book opened.
	 */
	public static void clear() {
		drawHeld = false;
		eraseHeld = false;
		pickHeld = false;
	}

	private static void set(MouseButtonEvent event, boolean held) {
		Options options = Minecraft.getInstance().options;

		// Use before attack, because a player who has bound both to the same
		// button is asking for the destructive one to lose.
		if (options.keyUse.matchesMouse(event)) {
			eraseHeld = held;
			return;
		}

		// Pick block is middle click by default, and picking the ink under the
		// cursor is the same idea applied to a page.
		if (options.keyPickItem.matchesMouse(event)) {
			pickHeld = held;
			return;
		}

		// keyAttack, or a button bound to nothing at all. Drawing is the right
		// default for the unknown case: a button that draws when you did not
		// expect it to is a surprise, while a button that does nothing looks
		// like a broken mod.
		drawHeld = held;
	}
}
