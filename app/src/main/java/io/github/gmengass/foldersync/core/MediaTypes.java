package io.github.gmengass.foldersync.core;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** File types Immich accepts, from server/src/utils/mime-types.ts at v2.7.5. */
public final class MediaTypes {
    private static final Set<String> EXTENSIONS = new HashSet<>(Arrays.asList((
            "3fr ari arw cap cin cr2 cr3 crw dcr dng erf fff iiq k25 kdc mrw nef nrw orf ori pef psd raf raw "
            + "rw2 rwl sr2 srf srw x3f avif bmp gif jpeg jpg png webp heic heif hif insp jp2 jpe jxl svg tif tiff "
            + "3gp 3gpp avi flv insv m2t m2ts m4v mkv mov mp4 mpe mpeg mpg mts mxf ts vob webm wmv").split(" ")));

    private MediaTypes() {}

    public static boolean isSupported(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 && EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }
}
