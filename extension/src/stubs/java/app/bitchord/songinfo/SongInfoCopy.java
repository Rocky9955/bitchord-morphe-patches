package app.bitchord.songinfo;

import android.content.Context;
import com.music.bitchord.data.model.DetailPage;
import com.music.bitchord.data.model.Song;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;

/** The class in the v2.1 songinfo extension, which does the copying. */
public final class SongInfoCopy {
    public static Function0<Unit> NO_OP;
    public static native Function0<Unit> headerAction(Context context, Song song);
    public static native Function0<Unit> albumAction(Context context, String label, String value);
    public static native Function0<Unit> releaseAlbumAction(Context context, DetailPage page, String artistLine, Song firstSong);
    public static native Function0<Unit> nowPlayingSongAction(Context context, Song song);
    public static native Function0<Unit> openPageClickAction(String pageId, Function1<String, Unit> onOpen);
}
