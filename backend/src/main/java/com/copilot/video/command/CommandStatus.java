package com.copilot.video.command;

/** RECEIVED is the only state used until the AI command engine exists. */
public enum CommandStatus {
    RECEIVED, PROCESSING, APPLIED, FAILED
}
