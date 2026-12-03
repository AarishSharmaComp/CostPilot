package com.costpilot.aws.service;

import java.util.List;

/** Canonical metric contract for persisted samples and quality summaries. */
record MetricDefinition(
        String storedName,
        String namespace,
        String cloudWatchName,
        String statistic,
        String cloudWatchUnit,
        String storedUnit,
        String summaryUnit,
        boolean normalizeByPeriod,
        String missingReason
) {
    static final MetricDefinition CPU = new MetricDefinition(
            "CPUUtilization", "AWS/EC2", "CPUUtilization", "Average",
            "Percent", "Percent", "Percent", false,
            "No CPU samples were returned for this observation window."
    );
    static final MetricDefinition NETWORK_IN = rate(
            "NetworkIn", "AWS/EC2", "NetworkIn", "Bytes", "Bytes/Second",
            "No network-in samples were returned for this observation window."
    );
    static final MetricDefinition NETWORK_OUT = rate(
            "NetworkOut", "AWS/EC2", "NetworkOut", "Bytes", "Bytes/Second",
            "No network-out samples were returned for this observation window."
    );
    static final MetricDefinition DISK_READ_BYTES = rate(
            "DiskReadBytes", "AWS/EC2", "DiskReadBytes", "Bytes", "Bytes/Second",
            "No instance-store disk samples were returned; this metric does not measure EBS activity."
    );
    static final MetricDefinition DISK_WRITE_BYTES = rate(
            "DiskWriteBytes", "AWS/EC2", "DiskWriteBytes", "Bytes", "Bytes/Second",
            "No instance-store disk samples were returned; this metric does not measure EBS activity."
    );
    static final MetricDefinition DISK_READ_OPS = rate(
            "DiskReadOps", "AWS/EC2", "DiskReadOps", "Count", "Operations/Second",
            "No instance-store disk samples were returned; this metric does not measure EBS activity."
    );
    static final MetricDefinition DISK_WRITE_OPS = rate(
            "DiskWriteOps", "AWS/EC2", "DiskWriteOps", "Count", "Operations/Second",
            "No instance-store disk samples were returned; this metric does not measure EBS activity."
    );
    static final MetricDefinition EBS_READ_BYTES = rate(
            "EBSReadBytes", "AWS/EC2", "EBSReadBytes", "Bytes", "Bytes/Second",
            "No EBS read samples were returned; AWS publishes these instance-level metrics only for supported Nitro instances."
    );
    static final MetricDefinition EBS_WRITE_BYTES = rate(
            "EBSWriteBytes", "AWS/EC2", "EBSWriteBytes", "Bytes", "Bytes/Second",
            "No EBS write samples were returned; AWS publishes these instance-level metrics only for supported Nitro instances."
    );
    static final MetricDefinition EBS_READ_OPS = rate(
            "EBSReadOps", "AWS/EC2", "EBSReadOps", "Count", "Operations/Second",
            "No EBS read-operation samples were returned; AWS publishes these instance-level metrics only for supported Nitro instances."
    );
    static final MetricDefinition EBS_WRITE_OPS = rate(
            "EBSWriteOps", "AWS/EC2", "EBSWriteOps", "Count", "Operations/Second",
            "No EBS write-operation samples were returned; AWS publishes these instance-level metrics only for supported Nitro instances."
    );
    static final MetricDefinition MEMORY_USED_PERCENT = new MetricDefinition(
            "mem_used_percent", "CWAgent", "mem_used_percent", "Average",
            "Percent", "Percent", "Percent", false,
            "No CWAgent mem_used_percent samples were returned; metric discovery needs cloudwatch:ListMetrics and an existing CloudWatch Agent configuration."
    );

    static final List<MetricDefinition> ALL = List.of(
            CPU,
            NETWORK_IN,
            NETWORK_OUT,
            DISK_READ_BYTES,
            DISK_WRITE_BYTES,
            DISK_READ_OPS,
            DISK_WRITE_OPS,
            EBS_READ_BYTES,
            EBS_WRITE_BYTES,
            EBS_READ_OPS,
            EBS_WRITE_OPS,
            MEMORY_USED_PERCENT
    );

    private static MetricDefinition rate(
            String name,
            String namespace,
            String cloudWatchName,
            String unit,
            String summaryUnit,
            String missingReason
    ) {
        return new MetricDefinition(
                name, namespace, cloudWatchName, "Sum", unit, unit,
                summaryUnit, true, missingReason
        );
    }
}
