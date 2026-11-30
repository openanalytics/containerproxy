/*
 * ContainerProxy
 *
 * Copyright (C) 2016-2026 Open Analytics
 *
 * ===========================================================================
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the Apache License as published by
 * The Apache Software Foundation, either version 2 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * Apache License for more details.
 *
 * You should have received a copy of the Apache License
 * along with this program.  If not, see <http://www.apache.org/licenses/>
 */
package eu.openanalytics.containerproxy.test.unit;

import eu.openanalytics.containerproxy.backend.docker.CgroupMemoryReader;
import eu.openanalytics.containerproxy.model.runtime.ProxyResources;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class TestCgroupMemoryReader {

    @TempDir
    Path root;

    @Test
    public void testExpandSystemdSlice() {
        Assertions.assertEquals("system.slice", CgroupMemoryReader.expandSystemdSlice("system.slice"));
        Assertions.assertEquals("apps.slice/apps-team_a.slice", CgroupMemoryReader.expandSystemdSlice("apps-team_a.slice"));
        Assertions.assertEquals("a.slice/a-b.slice/a-b-c.slice", CgroupMemoryReader.expandSystemdSlice("a-b-c.slice"));
        Assertions.assertEquals("", CgroupMemoryReader.expandSystemdSlice("-.slice"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> CgroupMemoryReader.expandSystemdSlice("/docker"));
    }

    @Test
    public void testContainerCgroupPath() {
        Assertions.assertEquals("system.slice/docker-abc.scope", CgroupMemoryReader.containerCgroupPath("systemd", null, "abc"));
        Assertions.assertEquals("apps.slice/apps-x.slice/docker-abc.scope", CgroupMemoryReader.containerCgroupPath("systemd", "apps-x.slice", "abc"));
        Assertions.assertEquals("docker/abc", CgroupMemoryReader.containerCgroupPath("cgroupfs", "", "abc"));
        Assertions.assertEquals("apps/x/abc", CgroupMemoryReader.containerCgroupPath("cgroupfs", "/apps/x/", "abc"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> CgroupMemoryReader.containerCgroupPath("other", null, "abc"));
    }

    @Test
    public void testParentPath() {
        Assertions.assertEquals("apps.slice/apps-x.slice", CgroupMemoryReader.parentPath("apps.slice/apps-x.slice/docker-abc.scope"));
        Assertions.assertNull(CgroupMemoryReader.parentPath("docker-abc.scope"));
    }

    @Test
    public void testReadMemory() throws IOException {
        writeCgroup("apps.slice/docker-abc.scope", "1000", "anon 600\ninactive_file 300\nactive_file 100\n", "4096\n");
        writeCgroup("apps.slice", "5000", "inactive_file 6000\n", "max\n");
        CgroupMemoryReader reader = new CgroupMemoryReader(root);

        Assertions.assertEquals(new ProxyResources.MemoryUsage(700, 4096L), reader.readMemory("apps.slice/docker-abc.scope"));
        // inactive file cache larger than the usage must not give a negative value
        Assertions.assertEquals(new ProxyResources.MemoryUsage(0, null), reader.readMemory("apps.slice"));
    }

    @Test
    public void testReadMemoryRejectsPathOutsideRoot() {
        CgroupMemoryReader reader = new CgroupMemoryReader(root);
        Assertions.assertThrows(IOException.class, () -> reader.readMemory("../etc"));
    }

    private void writeCgroup(String path, String current, String stat, String max) throws IOException {
        Path dir = Files.createDirectories(root.resolve(path));
        Files.writeString(dir.resolve("memory.current"), current + "\n");
        Files.writeString(dir.resolve("memory.stat"), stat);
        Files.writeString(dir.resolve("memory.max"), max);
    }

}
