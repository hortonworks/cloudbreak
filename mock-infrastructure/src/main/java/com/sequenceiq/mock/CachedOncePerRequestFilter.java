package com.sequenceiq.mock;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

@Component
public class CachedOncePerRequestFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {
        // A limit is mandatory since Framework 7; MAX_VALUE keeps bodies fully re-readable, which is the
        // only reason this filter exists. It is a cap, not a pre-allocation (CB-35263).
        HttpServletRequestWrapper req = new ContentCachingRequestWrapper(request, Integer.MAX_VALUE);
        filterChain.doFilter(req, response);
    }
}
