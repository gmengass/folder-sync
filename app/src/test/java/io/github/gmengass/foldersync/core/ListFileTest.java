package io.github.gmengass.foldersync.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

public class ListFileTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    private final List<ListFile.Entry> read = new ArrayList<>();

    private static String export(int files) throws IOException {
        StringWriter out = new StringWriter();
        ListFile.Export export = new ListFile.Export(out,
                List.of(new ListFile.SavedFolder("content://tree/a", "Città \"x\"", true)));
        for (int i = 0; i < files; i++) {
            export.add(new ListFile.Entry("content://tree/a", "line\nbreak " + i, i, 5_000_000_000L, SHA, "asset" + i));
        }
        assertEquals(files, export.finish());
        return out.toString();
    }

    private String problem(String text) {
        return assertThrows(IOException.class, () -> ListFile.read(new StringReader(text), read::add)).getMessage();
    }

    @Test public void readsBackWhatItWrote() throws Exception {
        List<ListFile.SavedFolder> folders = ListFile.read(new StringReader(export(3)), read::add);
        assertEquals("Città \"x\"", folders.get(0).name);
        assertTrue(folders.get(0).subfolders);
        assertEquals(3, read.size());
        assertEquals("line\nbreak 2", read.get(2).id);
        assertEquals(2, read.get(2).size);
        assertEquals(5_000_000_000L, read.get(2).modified);
        assertEquals(SHA, read.get(2).sha1);
        assertEquals("asset2", read.get(2).asset);
    }

    @Test public void readsAnEmptyList() throws Exception {
        assertEquals(1, ListFile.read(new StringReader(export(0)), read::add).size());
    }

    @Test public void refusesACutOffList() throws Exception {
        String text = export(3);
        String noEnd = text.substring(0, text.lastIndexOf("\n", text.length() - 2) + 1);
        assertTrue(problem(noEnd).contains("incomplete"));
        assertTrue(problem(text.substring(0, text.length() - 60)).contains("damaged"));
        String[] lines = text.split("\n");
        assertTrue(problem(lines[0] + "\n" + lines[1] + "\n" + lines[4]).contains("incomplete"));
    }

    @Test public void refusesOtherFiles() throws Exception {
        assertTrue(problem("").contains("isn't a Folder Sync list"));
        assertTrue(problem("\u0000\u0001video").contains("isn't a Folder Sync list"));
        assertTrue(problem("{\"hello\":1}").contains("isn't a Folder Sync list"));
        assertTrue(problem(export(1).replace("\"version\":1", "\"version\":2")).contains("newer version"));
        assertTrue(problem(export(1).replace(SHA, "zz")).contains("damaged"));
    }
}
