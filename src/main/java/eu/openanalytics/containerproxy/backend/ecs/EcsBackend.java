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
package eu.openanalytics.containerproxy.backend.ecs;

import eu.openanalytics.containerproxy.ContainerFailedToStartException;
import eu.openanalytics.containerproxy.backend.AbstractContainerBackend;
import eu.openanalytics.containerproxy.event.NewProxyEvent;
import eu.openanalytics.containerproxy.model.runtime.Container;
import eu.openanalytics.containerproxy.model.runtime.ExistingContainerInfo;
import eu.openanalytics.containerproxy.model.runtime.PortMappings;
import eu.openanalytics.containerproxy.model.runtime.Proxy;
import eu.openanalytics.containerproxy.model.runtime.ProxyStartupLog;
import eu.openanalytics.containerproxy.model.runtime.runtimevalues.BackendContainerName;
import eu.openanalytics.containerproxy.model.runtime.runtimevalues.BackendContainerNameKey;
import eu.openanalytics.containerproxy.model.runtime.runtimevalues.ContainerImageKey;
import eu.openanalytics.containerproxy.model.runtime.runtimevalues.PortMappingsKey;
import eu.openanalytics.containerproxy.model.runtime.runtimevalues.RuntimeValue;
import eu.openanalytics.containerproxy.model.runtime.runtimevalues.RuntimeValueKey;
import eu.openanalytics.containerproxy.model.runtime.runtimevalues.UserGroupsKey;
import eu.openanalytics.containerproxy.model.spec.ContainerSpec;
import eu.openanalytics.containerproxy.model.spec.ProxySpec;
import eu.openanalytics.containerproxy.spec.IProxySpecProvider;
import eu.openanalytics.containerproxy.util.EnvironmentUtils;
import eu.openanalytics.containerproxy.util.Retrying;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.util.Pair;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ecs.EcsClient;
import software.amazon.awssdk.services.ecs.model.Attachment;
import software.amazon.awssdk.services.ecs.model.AwsVpcConfiguration;
import software.amazon.awssdk.services.ecs.model.Compatibility;
import software.amazon.awssdk.services.ecs.model.ContainerDefinition;
import software.amazon.awssdk.services.ecs.model.DescribeTasksResponse;
import software.amazon.awssdk.services.ecs.model.EFSAuthorizationConfig;
import software.amazon.awssdk.services.ecs.model.EFSVolumeConfiguration;
import software.amazon.awssdk.services.ecs.model.EphemeralStorage;
import software.amazon.awssdk.services.ecs.model.KeyValuePair;
import software.amazon.awssdk.services.ecs.model.LaunchType;
import software.amazon.awssdk.services.ecs.model.LogConfiguration;
import software.amazon.awssdk.services.ecs.model.LogDriver;
import software.amazon.awssdk.services.ecs.model.MountPoint;
import software.amazon.awssdk.services.ecs.model.NetworkConfiguration;
import software.amazon.awssdk.services.ecs.model.NetworkMode;
import software.amazon.awssdk.services.ecs.model.PropagateTags;
import software.amazon.awssdk.services.ecs.model.RegisterTaskDefinitionResponse;
import software.amazon.awssdk.services.ecs.model.RepositoryCredentials;
import software.amazon.awssdk.services.ecs.model.RunTaskResponse;
import software.amazon.awssdk.services.ecs.model.RuntimePlatform;
import software.amazon.awssdk.services.ecs.model.Secret;
import software.amazon.awssdk.services.ecs.model.Tag;
import software.amazon.awssdk.services.ecs.model.Task;
import software.amazon.awssdk.services.ecs.model.Volume;
import software.amazon.awssdk.services.sts.StsClient;

import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@Component
@ConditionalOnProperty(name = "proxy.container-backend", havingValue = "ecs")
public class EcsBackend extends AbstractContainerBackend {

    private static final String PROPERTY_PREFIX = "proxy.ecs.";
    private static final String PROPERTY_CLUSTER = "name";
    private static final String PROPERTY_REGION = "region";
    private static final String PROPERTY_SERVICE_WAIT_TIME = "service-wait-time";
    private static final Pattern TAG_VALUE_PATTERN = Pattern.compile("^[a-zA-Z0-9 +-=._:/@]*$");
    private static final Pattern LOG_GROUP_REPLACE_PATTERN = Pattern.compile("[^a-zA-Z0-9_\\-.#]");
    private static final List<RuntimeValueKey<?>> IGNORED_RUNTIME_VALUES = Arrays.asList(PortMappingsKey.inst, UserGroupsKey.inst);
    private static final List<String> STARTING_STATES = List.of("PROVISIONING", "PENDING", "ACTIVATING");
    private static final List<String> STOPPING_STATES = List.of("DEACTIVATING", "STOPPING", "DEPROVISIONING", "STOPPED", "DELETED");
    private static final Tag TO_DELETE_TAG = Tag.builder().key("openanalytics.eu/sp-to-delete").value("true").build();

    private EcsClient ecsClient;
    private Boolean enableCloudWatch;
    private String cloudWatchGroupPrefix;
    private String cloudWatchRegion;
    private String cloudWatchStreamPrefix;
    private List<String> subnets;
    private List<String> securityGroups;
    private int totalWaitMs;
    private String cluster;
    private String defaultRepositoryCredentialsParameter;
    private String region;
    private String accountId;

    @Inject
    private IProxySpecProvider proxySpecProvider;

    @Override
    @PostConstruct
    public void initialize() {
        super.initialize();

        region = getProperty(PROPERTY_REGION);
        if (region == null) {
            throw new IllegalStateException("Error in configuration of ECS backend: proxy.ecs.region not set");
        }

        ecsClient = EcsClient.builder()
            .region(Region.of(region))
            .build();

        cluster = getProperty(PROPERTY_CLUSTER);
        subnets = EnvironmentUtils.readList(environment, "proxy.ecs.subnets");
        securityGroups = EnvironmentUtils.readList(environment, "proxy.ecs.security-groups");
        totalWaitMs = environment.getProperty(PROPERTY_PREFIX + PROPERTY_SERVICE_WAIT_TIME, Integer.class, 180000);

        enableCloudWatch = EnvironmentUtils.getProperty(environment, "proxy.ecs.enable-cloud-watch", "proxy.ecs.enable-cloudwatch", Boolean.class, false);
        cloudWatchGroupPrefix = environment.getProperty("proxy.ecs.cloud-watch-group-prefix", String.class, "/ecs/");
        cloudWatchRegion = environment.getProperty("proxy.ecs.cloud-watch-region", String.class, getProperty(PROPERTY_REGION));
        cloudWatchStreamPrefix = environment.getProperty("proxy.ecs.cloud-watch-stream-prefix", String.class, "ecs");
        defaultRepositoryCredentialsParameter = environment.getProperty("proxy.ecs.default-repository-credentials-parameter", String.class);

        if (cluster == null) {
            throw new IllegalStateException("Error in configuration of ECS backend: proxy.ecs.cluster not set to name of cluster");
        }

        if (subnets == null || subnets.isEmpty()) {
            throw new IllegalStateException("Error in configuration of ECS backend: need at least one subnet in proxy.ecs.subnets");
        }

        if (securityGroups == null || securityGroups.isEmpty()) {
            throw new IllegalStateException("Error in configuration of ECS backend: need at least one security group in proxy.ecs.security-groups");
        }

        if (isPrivileged()) {
            throw new IllegalStateException("Error in configuration of ECS backend: config has 'privileged: true' configured, this is not supported by ECS fargated");
        }

        for (ProxySpec spec : proxySpecProvider.getSpecs()) {
            ContainerSpec containerSpec = spec.getContainerSpecs().getFirst();
            if (!containerSpec.getMemoryRequest().isOriginalValuePresent()) {
                throw new IllegalStateException(String.format("Error in configuration of specs: spec with id '%s' has non 'memory-request' configured, this is required for running on ECS fargate", spec.getId()));
            }
            if (!containerSpec.getCpuRequest().isOriginalValuePresent()) {
                throw new IllegalStateException(String.format("Error in configuration of specs: spec with id '%s' has non 'cpu-request' configured, this is required for running on ECS fargate", spec.getId()));
            }
            if (containerSpec.getMemoryLimit().isOriginalValuePresent()) {
                throw new IllegalStateException(String.format("Error in configuration of specs: spec with id '%s' has 'memory-limit' configured, this is not supported by ECS fargate", spec.getId()));
            }
            if (containerSpec.getCpuLimit().isOriginalValuePresent()) {
                throw new IllegalStateException(String.format("Error in configuration of specs: spec with id '%s' has 'cpu-limit' configured, this is not supported by ECS fargate", spec.getId()));
            }
            if (containerSpec.isPrivileged()) {
                throw new IllegalStateException(String.format("Error in configuration of specs: spec with id '%s' has 'privileged: true' configured, this is not supported by ECS fargate", spec.getId()));
            }
            if (containerSpec.getDns().isOriginalValuePresent()) {
                throw new IllegalStateException(String.format("Error in configuration of specs: spec with id '%s' has 'dns' configured, this is not supported by ECS fargate", spec.getId()));
            }
        }

        try (StsClient stsClient = StsClient.create()) {
            accountId = stsClient.getCallerIdentity().account();
        }
    }

    @Override
    public Proxy startContainer(Authentication user, Container initialContainer, ContainerSpec spec, Proxy proxy, ProxySpec proxySpec, ProxyStartupLog.ProxyStartupLogBuilder proxyStartupLogBuilder) throws ContainerFailedToStartException {
        Container.ContainerBuilder rContainerBuilder = initialContainer.toBuilder();
        String containerId = UUID.randomUUID().toString();
        rContainerBuilder.id(containerId);

        EcsSpecExtension specExtension = proxySpec.getSpecExtension(EcsSpecExtension.class);
        try {
            List<Tag> tags = new ArrayList<>();
            Stream.concat(
                    proxy.getRuntimeValues().values().stream(),
                    initialContainer.getRuntimeValues().values().stream()
                )
                .filter(v -> !IGNORED_RUNTIME_VALUES.contains(v.getKey()))
                .forEach(runtimeValue -> {
                    String value = runtimeValue.toString();
                    if (runtimeValue.getKey().getIncludeAsLabel() || runtimeValue.getKey().getIncludeAsAnnotation()) {
                        if (validateEcsTagValue(proxy, runtimeValue.getKey().getKeyAsLabel(), value)) {
                            tags.add(Tag.builder().key(runtimeValue.getKey().getKeyAsLabel()).value(value).build());
                        }
                    }
                });

            for (Map.Entry<String, String> label : spec.getLabels().getValueOrDefault(new HashMap<>()).entrySet()) {
                if (validateEcsTagValue(proxy, label.getKey(), label.getValue())) {
                    tags.add(Tag.builder().key(label.getKey()).value(label.getValue()).build());
                }
            }

            String taskDefinitionArn = getTaskDefinition(user, spec, specExtension, proxy, initialContainer, tags);

            // tell the status service we are starting the pod/container
            proxyStartupLogBuilder.startingContainer(initialContainer.getIndex());
            RunTaskResponse runTaskResponse = ecsClient.runTask(builder -> builder
                .cluster(cluster)
                .count(1)
                .taskDefinition(taskDefinitionArn)
                .propagateTags(PropagateTags.TASK_DEFINITION)
                .networkConfiguration(NetworkConfiguration.builder()
                    .awsvpcConfiguration(AwsVpcConfiguration.builder()
                        .subnets(subnets)
                        .securityGroups(securityGroups)
                        .build())
                    .build())
                .launchType(LaunchType.FARGATE)
                .enableExecuteCommand(specExtension.getEcsEnableExecuteCommand().getValueOrDefault(false))
                .tags(tags));

            if (!runTaskResponse.hasTasks()) {
                throw new ContainerFailedToStartException("No task in taskResponse", null, rContainerBuilder.build());
            }

            String taskArn = runTaskResponse.tasks().getFirst().taskArn();

            rContainerBuilder.addRuntimeValue(new RuntimeValue(BackendContainerNameKey.inst, new BackendContainerName(taskArn)), false);
            applicationEventPublisher.publishEvent(new NewProxyEvent(proxy.toBuilder().updateContainer(rContainerBuilder.build()).build(), user));

            boolean serviceReady;
            if (Retrying.retry((currentAttempt, maxAttempts) -> {
                DescribeTasksResponse response = ecsClient.describeTasks(builder -> builder
                    .cluster(cluster)
                    .tasks(taskArn));

                if (response.hasTasks()) {
                    Task task = response.tasks().getFirst();
                    if (task.lastStatus().equals("RUNNING")) {
                        return Retrying.SUCCESS;
                    } else if (!STARTING_STATES.contains(task.lastStatus()) || !task.desiredStatus().equals("RUNNING")) {
                        slog.warn(proxy, String.format("ECS container failed: task not running, stopCode: '%s', stoppingAt: '%s', stoppedAt: '%s', stoppedReason: '%s'", task.stopCode(), task.stoppingAt(), task.stoppedAt(),
                            task.stoppedReason()));
                        return new Retrying.Result(false, false);
                    }
                }
                return Retrying.FAILURE;
            }, totalWaitMs, "ECS Task", 10, proxy, slog)) serviceReady = true;
            else serviceReady = false;

            if (!serviceReady) {
                throw new ContainerFailedToStartException("Service failed to start", null, rContainerBuilder.build());
            }

            proxyStartupLogBuilder.containerStarted(initialContainer.getIndex());

            String image = ecsClient.describeTasks(builder -> builder.cluster(cluster).tasks(taskArn)).tasks().getFirst().containers().getFirst().image();
            rContainerBuilder.addRuntimeValue(new RuntimeValue(ContainerImageKey.inst, image), false);

            Map<Integer, Integer> portBindings = new HashMap<>();
            Container rContainer = rContainerBuilder.build();
            Map<String, URI> targets = setupPortMappingExistingProxy(proxy, rContainer, portBindings);
            return proxy.toBuilder().addTargets(targets).updateContainer(rContainer).build();
        } catch (ContainerFailedToStartException t) {
            throw t;
        } catch (InterruptedException interruptedException) {
            Thread.currentThread().interrupt();
            throw new ContainerFailedToStartException("ECS container failed to start", interruptedException, rContainerBuilder.build());
        } catch (Throwable throwable) {
            throw new ContainerFailedToStartException("ECS container failed to start", throwable, rContainerBuilder.build());
        }
    }

    private String getTaskDefinition(Authentication user, ContainerSpec spec, EcsSpecExtension specExtension, Proxy proxy, Container initialContainer, List<Tag> tags) throws IOException {
        if (spec.getImage().getValue().startsWith("arn:aws:ecs:")) {
            // external task definition
            return spec.getImage().getValue();
        }

        List<KeyValuePair> env = buildEnv(user, spec, proxy).entrySet().stream()
            .map(v -> KeyValuePair.builder().name(v.getKey()).value(v.getValue()).build())
            .toList();

        Map<String, String> dockerLabels = spec.getLabels().getValueOrDefault(new HashMap<>());
        Stream.concat(
            proxy.getRuntimeValues().values().stream(),
            initialContainer.getRuntimeValues().values().stream()
        ).forEach(runtimeValue -> {
            if (runtimeValue.getKey().getIncludeAsLabel() || runtimeValue.getKey().getIncludeAsAnnotation()) {
                dockerLabels.put(runtimeValue.getKey().getKeyAsLabel(), runtimeValue.toString());
            }
        });

        Pair<List<Volume>, List<MountPoint>> volumes = getVolumes(spec, specExtension);

        EphemeralStorage ephemeralStorage = EphemeralStorage
            .builder()
            .sizeInGiB(specExtension.ecsEphemeralStorageSize.getValueOrDefault(21))
            .build();

        // name of the container inside the task (it's not possible to choose a name for the task)
        // automatically used in the cloudwatch stream name
        String containerName = StringUtils.left(spec.getResourceName().getValueOrDefault("sp-container-" + proxy.getId() + "-" + initialContainer.getIndex()), 255);

        ContainerDefinition.Builder containerDefinitionBuilder = ContainerDefinition.builder()
            .name(containerName)
            .image(spec.getImage().getValue())
            .command(spec.getCmd().getValueOrNull())
            .environment(env)
            .stopTimeout(2)
            .dockerLabels(dockerLabels)
            .logConfiguration(getLogConfiguration(proxy.getSpecId()))
            .mountPoints(volumes.getSecond())
            .secrets(getSecrets(specExtension))
            .readonlyRootFilesystem(specExtension.getEcsReadonlyRootFilesystem().getValueOrDefault(false));

        String credentials = specExtension.getEcsRepositoryCredentialsParameter().getValueOrDefault(defaultRepositoryCredentialsParameter);
        if (credentials != null && !credentials.isBlank()) {
            containerDefinitionBuilder.repositoryCredentials(RepositoryCredentials.builder().credentialsParameter(credentials).build());
        }

        RegisterTaskDefinitionResponse registerTaskDefinitionResponse = ecsClient.registerTaskDefinition(builder -> builder
            .family("sp-task-definition-" + proxy.getId()) // family is a name for the task definition
            .containerDefinitions(containerDefinitionBuilder.build())
            .networkMode(NetworkMode.AWSVPC) // only option when using fargate
            .requiresCompatibilities(Compatibility.FARGATE)
            .cpu(spec.getCpuRequest().getValue()) // required by fargate
            .memory(spec.getMemoryRequest().getValue()) // required by fargate
            .taskRoleArn(specExtension.ecsTaskRole.getValueOrNull())
            .executionRoleArn(specExtension.ecsExecutionRole.getValueOrNull())
            .runtimePlatform(RuntimePlatform.builder()
                .cpuArchitecture(specExtension.ecsCpuArchitecture.getValueOrNull())
                .operatingSystemFamily(specExtension.ecsOperationSystemFamily.getValueOrNull())
                .build()
            )
            .ephemeralStorage(ephemeralStorage)
            .volumes(volumes.getFirst())
            .tags(tags));

        return registerTaskDefinitionResponse.taskDefinition().taskDefinitionArn();
    }

    private LogConfiguration getLogConfiguration(String specId) {
        if (enableCloudWatch) {
            LogConfiguration.Builder logConfiguration = LogConfiguration.builder();
            logConfiguration.logDriver(LogDriver.AWSLOGS);
            HashMap<String, String> options = new HashMap<>();
            String sanitizedSpecId = LOG_GROUP_REPLACE_PATTERN.matcher(specId).replaceAll("");
            options.put("awslogs-group", cloudWatchGroupPrefix + "sp-" + sanitizedSpecId);
            options.put("awslogs-region", cloudWatchRegion);
            options.put("awslogs-stream-prefix", cloudWatchStreamPrefix);
            options.put("awslogs-create-group", "true");
            logConfiguration.options(options);
            return logConfiguration.build();
        }
        return null;
    }

    private Pair<List<Volume>, List<MountPoint>> getVolumes(ContainerSpec spec, EcsSpecExtension specExtension) {
        List<String> volumeNames = new ArrayList<>();
        List<Volume> volumeConfigurations = new ArrayList<>();
        for (EcsEfsVolume volume : specExtension.getEcsEfsVolumes()) {
            EFSVolumeConfiguration.Builder efsVolumeConfiguration = EFSVolumeConfiguration.builder();
            efsVolumeConfiguration.fileSystemId(volume.getFileSystemId().getValue());
            efsVolumeConfiguration.rootDirectory(volume.getRootDirectory().getValueOrNull());
            if (volume.getTransitEncryption().getValueOrDefault(false)) {
                efsVolumeConfiguration.transitEncryption("ENABLED");
            }
            efsVolumeConfiguration.transitEncryptionPort(volume.getTransitEncryptionPort().getValueOrNull());

            EFSAuthorizationConfig.Builder authorizationConfig = EFSAuthorizationConfig.builder();
            authorizationConfig.accessPointId(volume.getAccessPointId().getValueOrNull());
            if (volume.getEnableIam().getValueOrDefault(false)) {
                authorizationConfig.iam("ENABLED");
            }
            efsVolumeConfiguration.authorizationConfig(authorizationConfig.build());

            Volume finalVolume = Volume.builder()
                .efsVolumeConfiguration(efsVolumeConfiguration.build())
                .name(volume.getName().getValue())
                .build();

            volumeConfigurations.add(finalVolume);
            volumeNames.add(volume.getName().getValue());
        }

        for (String volume : specExtension.getEcsBindVolumes()) {
            volumeConfigurations.add(Volume.builder()
                .name(volume)
                .build()
            );
            volumeNames.add(volume);
        }

        List<MountPoint> mountPoints = new ArrayList<>();
        if (spec.getVolumes().isPresent()) {
            for (String volume : spec.getVolumes().getValue()) {
                String[] components = volume.split(":");
                if (components.length != 2 && components.length != 3) {
                    throw new IllegalArgumentException(String.format("Invalid volume configuration: %s, did not found correct components (e.g. 'myname:/mnt' or 'myname:/mnt:readonly')", volume));
                }
                String name = components[0];
                String containerPath = components[1];
                if (!volumeNames.contains(name)) {
                    throw new IllegalArgumentException(String.format("Invalid volume configuration: %s, no corresponding (EFS or bind) volume definition found", volume));
                }

                MountPoint.Builder mountPoint = MountPoint.builder();
                mountPoint.sourceVolume(name);
                mountPoint.containerPath(containerPath);

                if (components.length == 3) {
                    if (Objects.equals(components[2], "readonly")) {
                        mountPoint.readOnly(true);
                    } else {
                        throw new IllegalArgumentException(String.format("Invalid volume configuration: %s, third component must be equal to 'readonly' (or removed)", volume));
                    }
                }

                mountPoints.add(mountPoint.build());
            }
        }

        if (specExtension.ecsReadonlyRootFilesystem.getValueOrDefault(false)) {
            // if filesystem is read-only, mount read-write volume on /tmp
            volumeConfigurations.add(Volume.builder()
                .name("tmp")
                .build()
            );

            mountPoints.add(MountPoint.builder()
                .sourceVolume("tmp")
                .containerPath("/tmp")
                .build()
            );
        }

        return Pair.of(volumeConfigurations, mountPoints);
    }

    private List<Secret> getSecrets(EcsSpecExtension specExtension) {
        List<Secret> secrets = new ArrayList<>();
        for (EcsManagedSecret managedSecrets : specExtension.getEcsManagedSecrets()) {
            Secret.Builder secretBuilder = Secret.builder();
            secretBuilder.name(managedSecrets.getName().getValue());
            secretBuilder.valueFrom(managedSecrets.getValueFrom().getValue());
            secrets.add(secretBuilder.build());
        }
        return secrets;
    }

    @Override
    protected void doStopProxy(Proxy proxy) {
        if (Thread.currentThread().isInterrupted()) {
            // use stopProxies on shutdown of ShinyProxy
            return;
        }
        for (Container container : proxy.getContainers()) {
            String taskArn = container.getRuntimeValue(BackendContainerNameKey.inst);
            ecsClient.stopTask(builder -> builder.cluster(cluster).task(taskArn));

            // delete is ignored if task definition does not exist, this is the case if the task definition was not created by shinyproxy
            ecsClient.deregisterTaskDefinition(builder -> builder.taskDefinition("sp-task-definition-" + proxy.getId() + ":1"));
            ecsClient.deleteTaskDefinitions(builder -> builder.taskDefinitions("sp-task-definition-" + proxy.getId() + ":1"));
        }

        boolean isInactive = Retrying.retry((currentAttempt, maxAttempts) -> {
            for (Container container : proxy.getContainers()) {
                String taskArn = container.getRuntimeValue(BackendContainerNameKey.inst);
                DescribeTasksResponse response = ecsClient.describeTasks(builder -> builder
                    .cluster(cluster)
                    .tasks(taskArn));

                if (response.hasTasks() && !STOPPING_STATES.contains(response.tasks().getFirst().desiredStatus())) {
                    return Retrying.FAILURE;
                }
            }
            return Retrying.SUCCESS;
        }, totalWaitMs, "Stopping ECS Task", 0, proxy, slog);

        if (!isInactive) {
            slog.warn(proxy, "Container did not get into stopping state");
        }
    }

    @Override
    public void stopProxies(Collection<Proxy> proxies) {
        // ECS has strict rate limits, on shutdown we don't have enough time to stop all task and proxies
        // see https://docs.aws.amazon.com/AmazonECS/latest/APIReference/request-throttling.html
        // therefore we stop all tasks (rate limit = 40/s * 120s = 4800 tasks) and tag the TaskDefinitions with a tag (rate limit = 10/s)
        String taskDefinitionArnPrefix = String.format("arn:aws:ecs:%s:%s:task-definition/sp-task-definition-", region, accountId);
        String taskDefinitionArnSuffix = ":1";
        for (Proxy proxy : proxies) {
            for (Container container : proxy.getContainers()) {
                String taskArn = container.getRuntimeValue(BackendContainerNameKey.inst);
                try {
                    ecsClient.stopTask(builder -> builder.cluster(cluster).task(taskArn));
                } catch (Exception e) {
                    log.warn("Error stopping task: ", e);
                }
                try {
                    ecsClient.tagResource(builder -> builder
                        .resourceArn(taskDefinitionArnPrefix + proxy.getId() + taskDefinitionArnSuffix)
                        .tags(TO_DELETE_TAG)
                    );
                } catch (Exception e) {
                    log.warn("Error tagging task definition: ", e);
                }
            }
        }
    }

    @Override
    protected String getPropertyPrefix() {
        return PROPERTY_PREFIX;
    }

    @Override
    public List<ExistingContainerInfo> scanExistingContainers() {
        return new ArrayList<>();
    }

    @Override
    public boolean isProxyHealthy(Proxy proxy) {
        for (Container container : proxy.getContainers()) {
            Optional<Task> _task = getTask(container);
            if (_task.isEmpty()) {
                slog.warn(proxy, "ECS container failed: task not found");
                return false;
            }
            Task task = _task.get();
            if (!task.lastStatus().equals("RUNNING") || !task.desiredStatus().equals("RUNNING")) {
                slog.warn(proxy, String.format("ECS container failed: task not running, stopCode: '%s', stoppingAt: '%s', stoppedAt: '%s', stoppedReason: '%s'", task.stopCode(), task.stoppingAt(), task.stoppedAt(), task.stoppedReason()));
                return false;
            }
        }
        return true;
    }

    protected URI calculateTarget(Container container, PortMappings.PortMappingEntry portMapping, Integer hostPort) throws Exception {
        String targetHostName = "";
        int targetPort;

        Task task = getTask(container).orElseThrow(() -> new ContainerFailedToStartException("Task not found while calculating target", null, container));

        Attachment attachment = task.attachments().getFirst();
        for (KeyValuePair detail : attachment.details()) {
            if (detail.name().equals("privateIPv4Address")) {
                targetHostName = detail.value();
                break;
            }
            if (detail.name().equals("privateIPv6Address")) {
                targetHostName = detail.value();
                break;
            }
        }
        if (Objects.equals(targetHostName, "")) {
            throw new ContainerFailedToStartException("Could not find ip in attachment", null, container);
        }
        targetPort = portMapping.getPort();

        return new URI(String.format("%s://%s:%s%s", getDefaultTargetProtocol(), targetHostName, targetPort, portMapping.getTargetPath()));
    }

    /**
     * Removes task definitions that are marked for deletion.
     * On shutdown of ShinyProxy there is not enough time to delete the task definitions (because of the rate limit).
     */
    @Scheduled(initialDelay = 5, timeUnit = TimeUnit.MINUTES)
    public void cleanupTaskDefinitions() {
        if (environment.getProperty("proxy.store-mode", "None").equals("Redis")) {
            // no task-definitions to clean up if using Redis
            return;
        }

        List<String> toDelete = new ArrayList<>();
        for (String arn : ecsClient.listTaskDefinitionsPaginator().taskDefinitionArns()) {
            List<Tag> tags = ecsClient.listTagsForResource(builder -> builder.resourceArn(arn)).tags();
            if (tags.contains(TO_DELETE_TAG)) {
                toDelete.add(arn);
                try {
                    // sleep to respect rate limit
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        if (!toDelete.isEmpty()) {
            log.info("Deleting {} task definitions from previous run", toDelete.size());
            for (String arn : toDelete) {
                ecsClient.deregisterTaskDefinition(builder -> builder.taskDefinition(arn).build());
                ecsClient.deleteTaskDefinitions(builder -> builder.taskDefinitions(arn).build());
                try {
                    // sleep to respect rate limit
                    Thread.sleep(1250);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            log.info("Deleted {} task definitions", toDelete.size());
        }
    }

    private Optional<Task> getTask(Container container) {
        return getTaskInfo(container).flatMap(this::getTask);
    }

    private Optional<String> getTaskInfo(Container container) {
        BackendContainerName taskId = container.getRuntimeObjectOrNull(BackendContainerNameKey.inst);
        if (taskId == null) {
            return Optional.empty();
        }
        return Optional.of(taskId.getName());
    }

    private Optional<Task> getTask(String taskInfo) {
        List<Task> tasks = ecsClient.describeTasks(builder -> builder
            .cluster(cluster)
            .tasks(taskInfo)
            .build()
        ).tasks();

        return Optional.ofNullable(tasks.getFirst());
    }

    private boolean validateEcsTagValue(Proxy proxy, String key, String value) {
        if (value.length() > 256) {
            slog.warn(proxy, String.format("Not adding ECS tag \"%s\" because it is longer than 256 characters", key));
            return false;
        }
        if (!TAG_VALUE_PATTERN.matcher(value).matches()) {
            slog.warn(proxy, String.format("Not adding ECS tag \"%s\" because it is contains invalid characters (only a-zA-Z0-9 +-=._:/@ allowed)", key));
            return false;
        }

        return true;
    }

}
