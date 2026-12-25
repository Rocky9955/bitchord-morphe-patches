package app.bitchord.telegram;

/**
 * Which of several waiting reads of one file is downloaded first.
 *
 * <p>BitChord fetches a stream as up to four pieces at once, 8 MB in all, and plays them in order.
 * Serving the newest read first, as for a seek, brought the opening piece in last, so a song began
 * only after all 8 MB. Reads that close together are served from the front; further apart it was a
 * seek, and the newest is where the listener is now.
 */
final class PieceOrder {
    static final long TOGETHER = 8L * 1024 * 1024;

    private PieceOrder() {}

    static boolean before(
            TelegramStreamCoordinator.Registration reader,
            TelegramStreamCoordinator.Registration best) {
        long gap = reader.at - best.at;
        return gap == 0 || Math.abs(gap) > TOGETHER ? reader.id > best.id : gap < 0;
    }
}
