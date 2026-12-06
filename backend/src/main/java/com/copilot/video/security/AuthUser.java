package com.copilot.video.security;

import java.util.UUID;

public record AuthUser(UUID id, String email) {}
