package com.costpilot.aws.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Configuration shared by metric collection and observation quality. */
@Component
@ConfigurationProperties(prefix = "costpilot.metrics")
public class MetricCollectionProperties {

    private long observationWindowDays = 14;
    private Long observationWindowHours;
    private int periodSeconds = 300;
    private double minimumCoverageRatio = 0.90;
    private long staleAfterMinutes = 15;

    public long getObservationWindowDays() {
        return observationWindowDays;
    }

    public void setObservationWindowDays(long observationWindowDays) {
        this.observationWindowDays = observationWindowDays;
    }

    public Long getObservationWindowHours() {
        return observationWindowHours;
    }

    public void setObservationWindowHours(Long observationWindowHours) {
        this.observationWindowHours = observationWindowHours;
    }

    public long getObservationWindowSeconds() {
        if (observationWindowHours != null) {
            return Math.multiplyExact(observationWindowHours, 60L * 60);
        }
        return Math.multiplyExact(observationWindowDays, 24L * 60 * 60);
    }

    public int getPeriodSeconds() {
        return periodSeconds;
    }

    public void setPeriodSeconds(int periodSeconds) {
        this.periodSeconds = periodSeconds;
    }

    public double getMinimumCoverageRatio() {
        return minimumCoverageRatio;
    }

    public void setMinimumCoverageRatio(double minimumCoverageRatio) {
        this.minimumCoverageRatio = minimumCoverageRatio;
    }

    public long getStaleAfterMinutes() {
        return staleAfterMinutes;
    }

    public void setStaleAfterMinutes(long staleAfterMinutes) {
        this.staleAfterMinutes = staleAfterMinutes;
    }
}
