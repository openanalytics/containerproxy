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
package eu.openanalytics.containerproxy.backend;

import eu.openanalytics.containerproxy.ContainerProxyException;
import eu.openanalytics.containerproxy.ProxyFailedToStartException;
import eu.openanalytics.containerproxy.model.runtime.Container;
import eu.openanalytics.containerproxy.model.runtime.ExistingContainerInfo;
import eu.openanalytics.containerproxy.model.runtime.Proxy;
import eu.openanalytics.containerproxy.model.runtime.ProxyResources;
import eu.openanalytics.containerproxy.model.runtime.ProxyStartupLog;
import eu.openanalytics.containerproxy.model.runtime.ProxyStatus;
import eu.openanalytics.containerproxy.model.runtime.ProxyStopReason;
import eu.openanalytics.containerproxy.model.spec.ProxySpec;
import org.springframework.security.core.Authentication;

import java.io.OutputStream;
import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;

public interface IContainerBackend {

    /**
     * Start the given proxy, which may take some time depending on the type of backend.
     * The proxy will be in the {@link ProxyStatus#New} state before entering this method.
     * When this method returns, the proxy should be in the {@link ProxyStatus#Up} state.
     *
     * @param user                   the user starting the proxy
     * @param proxy                  the proxy to start
     * @param spec                   the spec of the proxy
     * @param proxyStartupLogBuilder the startupLog of this proxy
     * @throws ContainerProxyException If the startup fails for any reason.
     */
    Proxy startProxy(Authentication user, Proxy proxy, ProxySpec spec, ProxyStartupLog.ProxyStartupLogBuilder proxyStartupLogBuilder) throws ProxyFailedToStartException;

    /**
     * Stop the given proxy. Any resources used by the proxy should be released.
     *
     * @param proxy The proxy to stop.
     * @throws ContainerProxyException If an error occurs while stopping the proxy.
     */
    void stopProxy(Proxy proxy) throws ContainerProxyException;

    /**
     * Stops the given proxies. Might use different mechanism to stop the proxies.
     *
     * @param proxies proxies to stop
     */
    void stopProxies(Collection<Proxy> proxies);

    default void pauseProxy(Proxy proxy) {
        throw new IllegalStateException("PauseProxy not supported by backend");
    }

    default Proxy resumeProxy(Authentication user, Proxy proxy, ProxySpec proxySpec) throws ProxyFailedToStartException {
        throw new IllegalStateException("ResumeProxy not supported by backend");
    }

    /**
     * Get a function that will forward the standard output and standard error of
     * the given proxy's containers to two output streams.
     *
     * The function will be executed in a separate thread, and is assumed to block
     * until the container stops.
     *
     * @param proxy The proxy whose container output should be attached to the output streams.
     * @return A function that will attach the output, or null if this backend does
     * not support output attaching.
     */
    default BiConsumer<OutputStream, OutputStream> getOutputAttacher(Proxy proxy) {
        return getOutputAttacher(proxy, true);
    }

    /**
     * Get a function that will forward the standard output and standard error of
     * the given proxy's containers to two output streams.
     *
     * If follow is false the function does not follow the logs until the container stops.
     *
     * @param proxy The proxy whose container output should be attached to the output streams.
     * @param follow Whether to follow logs until the container stops.
     * @return A function that will attach the output, or null if this backend does
     * not support output attaching.
     */
    BiConsumer<OutputStream, OutputStream> getOutputAttacher(Proxy proxy, boolean follow);

    /**
     * Scans for running/existing apps that need to be recovered.
     *
     * @return a list of existing containers.
     */
    List<ExistingContainerInfo> scanExistingContainers() throws Exception;

    /**
     * Setups the port mapping for an existing proxy in exact the same way as if the proxy was newly created.
     *
     * @param proxy        The proxy to create the port mapping for.
     * @param container    The specific container to create the port mapping for.
     * @param portBindings The portbindings of this container, as generated by the scanExistingContainers method.
     */
    Map<String, URI> setupPortMappingExistingProxy(Proxy proxy, Container container, Map<Integer, Integer> portBindings) throws Exception;

    default Boolean supportsPause() {
        return false;
    }

    default Proxy addRuntimeValuesBeforeSpel(Authentication user, ProxySpec spec, Proxy proxy) throws ContainerProxyException {
        return proxy;
    }

    default Proxy addRuntimeValuesAfterSpel(Authentication user, ProxySpec spec, Proxy proxy) throws ContainerProxyException {
        return proxy;
    }

    /**
     * Checks the health of the proxy, by checking the health of the underlying container.
     * Assumes that the container has started and reached the running state.
     * @param proxy the proxy to check the health of
     * @return whether the proxy is healthy
     */
    boolean isProxyHealthy(Proxy proxy);

    /**
     * Gives the reason why an unhealthy proxy stopped working.
     * Must be called before the proxy is stopped, since stopping removes its containers.
     * @param proxy the unhealthy proxy
     * @return the stop reason, {@link ProxyStopReason#Crashed} when no more specific reason is known
     */
    default ProxyStopReason getCrashReason(Proxy proxy) {
        return ProxyStopReason.Crashed;
    }

    /**
     * @param proxy the proxy to get the resource usage of
     * @return the current resource usage, or empty if not supported by this backend or its configuration
     */
    default Optional<ProxyResources> getProxyResources(Proxy proxy) {
        return Optional.empty();
    }

}
