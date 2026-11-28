package com.costpilot.agent.service;

public class AgentServiceUnavailableException extends RuntimeException {
    public AgentServiceUnavailableException() {
        super("The AI agent service is unavailable.");
    }
}
