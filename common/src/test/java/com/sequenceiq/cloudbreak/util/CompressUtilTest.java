package com.sequenceiq.cloudbreak.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class CompressUtilTest {

    private CompressUtil underTest;

    @BeforeEach
    public void setUp() {
        underTest = new CompressUtil();
    }

    @Test
    public void testUpdateCompressedOutputFoldersAndCompareResults() throws IOException {
        // GIVEN
        // WHEN
        byte[] originalZipOutput = underTest.generateCompressedOutputFromFolders("test-salt/case1");
        byte[] updatedZipOutput = underTest.updateCompressedOutputFolders(List.of("test-salt/case2"), List.of("/salt/component1"), originalZipOutput);
        Map<String, String> mergedContentMap = underTest.getZipEntries(updatedZipOutput);
        boolean fullContentMatch = underTest.compareCompressedContent(originalZipOutput, updatedZipOutput);
        boolean component1ContentMatch = underTest.compareCompressedContent(originalZipOutput, updatedZipOutput, List.of("/salt/component1"));
        boolean component2ContentMatch = underTest.compareCompressedContent(originalZipOutput, updatedZipOutput, List.of("/salt/component2"));
        // THEN
        assertEquals("myinit1", mergedContentMap.get("/pillar/component1/init.sls"));
        assertEquals("mycomponent1", mergedContentMap.get("/salt/component2/component.sls"));
        assertEquals("mycomponent2", mergedContentMap.get("/salt/component1/component.sls"));
        assertFalse(fullContentMatch);
        assertFalse(component1ContentMatch);
        assertTrue(component2ContentMatch);
    }

    @Test
    public void testFilterCompressedContentDropsRejectedEntriesAndKeepsTheRest() throws IOException {
        // GIVEN
        byte[] originalZipOutput = underTest.generateCompressedOutputFromFolders("test-salt/case1");
        // WHEN
        byte[] filteredZipOutput = underTest.filterCompressedContent(originalZipOutput, name -> !name.startsWith("/pillar/"));
        // THEN
        Map<String, String> originalContentMap = underTest.getZipEntries(originalZipOutput);
        Map<String, String> filteredContentMap = underTest.getZipEntries(filteredZipOutput);
        assertTrue(originalContentMap.containsKey("/pillar/component1/init.sls"));
        assertFalse(filteredContentMap.containsKey("/pillar/component1/init.sls"));
        assertEquals(originalContentMap.get("/salt/component1/component.sls"), filteredContentMap.get("/salt/component1/component.sls"));
        assertEquals(originalContentMap.get("/salt/component2/component.sls"), filteredContentMap.get("/salt/component2/component.sls"));
        assertEquals(2, filteredContentMap.size());
    }

    @Test
    public void testFilterCompressedContentDropsDirectoryEntries() throws IOException {
        // GIVEN
        byte[] originalZipOutput = underTest.generateCompressedOutputFromFolders("test-salt/case1");
        // WHEN
        byte[] filteredZipOutput = underTest.filterCompressedContent(originalZipOutput, name -> !name.startsWith("/pillar/"));
        // THEN
        List<String> originalEntryNames = getEntryNames(originalZipOutput);
        List<String> filteredEntryNames = getEntryNames(filteredZipOutput);
        assertTrue(originalEntryNames.contains("/pillar/component1/"));
        assertTrue(filteredEntryNames.stream().noneMatch(name -> name.startsWith("/pillar/")));
        assertTrue(filteredEntryNames.contains("/salt/component1/component.sls"));
        assertTrue(filteredEntryNames.contains("/salt/component2/component.sls"));
    }

    @Test
    public void testFilterCompressedContentWithAcceptAllFilterKeepsEverything() throws IOException {
        // GIVEN
        byte[] originalZipOutput = underTest.generateCompressedOutputFromFolders("test-salt/case1");
        // WHEN
        byte[] filteredZipOutput = underTest.filterCompressedContent(originalZipOutput, name -> true);
        // THEN
        assertEquals(underTest.getZipEntries(originalZipOutput), underTest.getZipEntries(filteredZipOutput));
        assertEquals(getEntryNames(originalZipOutput), getEntryNames(filteredZipOutput));
    }

    @Test
    public void testFilterCompressedContentWithNullContentThrowsException() {
        assertThrows(IllegalArgumentException.class, () -> underTest.filterCompressedContent(null, name -> true));
    }

    private List<String> getEntryNames(byte[] zipContent) throws IOException {
        List<String> entryNames = new ArrayList<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipContent))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryNames.add(entry.getName());
            }
        }
        return entryNames;
    }
}
