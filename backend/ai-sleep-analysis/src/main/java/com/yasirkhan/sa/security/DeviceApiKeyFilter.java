package com.yasirkhan.sa.security;

import com.yasirkhan.sa.entity.Device;
import com.yasirkhan.sa.repository.DeviceRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class DeviceApiKeyFilter extends OncePerRequestFilter {

    public static final String DEVICE_UID_HEADER = "X-Device-Uid";
    public static final String DEVICE_KEY_HEADER = "X-Device-Key";
    public static final String IOT_PATH_PREFIX = "/api/v1/iot/";

    private final DeviceRepository deviceRepository;
    private final TokenHashingService tokenHashingService;

    public DeviceApiKeyFilter(DeviceRepository deviceRepository, TokenHashingService tokenHashingService) {
        this.deviceRepository = deviceRepository;
        this.tokenHashingService = tokenHashingService;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path == null || !path.startsWith(IOT_PATH_PREFIX);
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        String rawUid = request.getHeader(DEVICE_UID_HEADER);
        String rawKey = request.getHeader(DEVICE_KEY_HEADER);

        if (rawUid == null || rawUid.isBlank() || rawKey == null || rawKey.isBlank()) {
            SecurityContextHolder.clearContext();
            request.setAttribute(
                JwtAuthFilter.AUTH_ERROR_ATTR,
                "Both X-Device-Uid and X-Device-Key headers are required."
            );
            filterChain.doFilter(request, response);
            return;
        }

        String deviceUid = rawUid.trim();
        Optional<Device> deviceOpt = deviceRepository.findByDeviceUid(deviceUid);
        if (deviceOpt.isEmpty()) {
            SecurityContextHolder.clearContext();
            request.setAttribute(JwtAuthFilter.AUTH_ERROR_ATTR, "Invalid device credentials.");
            filterChain.doFilter(request, response);
            return;
        }

        Device device = deviceOpt.get();
        String computedHash = tokenHashingService.sha256Hex(rawKey.trim());
        if (!tokenHashingService.constantTimeEqualsHex(device.getKeyHash(), computedHash)) {
            SecurityContextHolder.clearContext();
            request.setAttribute(JwtAuthFilter.AUTH_ERROR_ATTR, "Invalid device credentials.");
            filterChain.doFilter(request, response);
            return;
        }

        AuthenticatedDevice principal = new AuthenticatedDevice(
            device.getId(),
            device.getUser().getId(),
            device.getDeviceUid(),
            device.getDeviceType()
        );
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
            principal,
            null,
            List.of(new SimpleGrantedAuthority("ROLE_DEVICE"))
        );
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);

        filterChain.doFilter(request, response);
    }
}
