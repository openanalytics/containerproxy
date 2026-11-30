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
package eu.openanalytics.containerproxy.backend.docker;

import eu.openanalytics.containerproxy.model.runtime.ProxyResources;
import org.apache.commons.lang3.StringUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the memory usage of Docker containers from a cgroup v2 hierarchy mounted at a given root.
 */
public class CgroupMemoryReader {

    public static final String DRIVER_SYSTEMD = "systemd";
    public static final String DRIVER_CGROUPFS = "cgroupfs";

    private final Path root;

    public CgroupMemoryReader(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public static boolean isSupportedDriver(String cgroupDriver) {
        return DRIVER_SYSTEMD.equals(cgroupDriver) || DRIVER_CGROUPFS.equals(cgroupDriver);
    }

    /**
     * Mirrors where dockerd places a container, relative to the cgroup root.
     */
    public static String containerCgroupPath(String cgroupDriver, String cgroupParent, String containerId) {
        boolean hasParent = StringUtils.isNotBlank(cgroupParent);
        if (DRIVER_SYSTEMD.equals(cgroupDriver)) {
            return join(expandSystemdSlice(hasParent ? cgroupParent : "system.slice"), "docker-" + containerId + ".scope");
        }
        if (DRIVER_CGROUPFS.equals(cgroupDriver)) {
            return join(StringUtils.strip(hasParent ? cgroupParent : "/docker", "/"), containerId);
        }
        throw new IllegalArgumentException("Unsupported cgroup driver: " + cgroupDriver);
    }

    /**
     * systemd nests slices by dash: {@code a-b.slice} lives in {@code a.slice/a-b.slice}.
     */
    public static String expandSystemdSlice(String slice) {
        if (!slice.endsWith(".slice")) {
            throw new IllegalArgumentException("Not a systemd slice: " + slice);
        }
        String name = slice.substring(0, slice.length() - ".slice".length());
        if (name.isEmpty() || name.equals("-")) {
            return "";
        }
        List<String> slices = new ArrayList<>();
        StringBuilder prefix = new StringBuilder();
        for (String part : name.split("-")) {
            if (!prefix.isEmpty()) {
                prefix.append('-');
            }
            prefix.append(part);
            slices.add(prefix + ".slice");
        }
        return String.join("/", slices);
    }

    /**
     * @return the parent cgroup path, or null when the cgroup is at the root
     */
    public static String parentPath(String cgroupPath) {
        int index = cgroupPath.lastIndexOf('/');
        return index <= 0 ? null : cgroupPath.substring(0, index);
    }

    public ProxyResources.MemoryUsage readMemory(String cgroupPath) throws IOException {
        Path dir = root.resolve(cgroupPath).normalize();
        if (!dir.startsWith(root)) {
            throw new IOException("cgroup path outside of the cgroup root: " + cgroupPath);
        }
        long current = Long.parseLong(Files.readString(dir.resolve("memory.current")).trim());
        // same working set as docker stats and the kubelet: page cache that can be reclaimed is not counted
        long used = Math.max(0, current - readStat(dir.resolve("memory.stat"), "inactive_file"));
        String max = Files.readString(dir.resolve("memory.max")).trim();
        return new ProxyResources.MemoryUsage(used, max.equals("max") ? null : Long.parseLong(max));
    }

    private static long readStat(Path statFile, String key) throws IOException {
        for (String line : Files.readAllLines(statFile)) {
            String[] fields = line.trim().split("\\s+");
            if (fields.length == 2 && fields[0].equals(key)) {
                return Long.parseLong(fields[1]);
            }
        }
        return 0;
    }

    private static String join(String parent, String child) {
        return parent.isEmpty() ? child : parent + "/" + child;
    }

}
