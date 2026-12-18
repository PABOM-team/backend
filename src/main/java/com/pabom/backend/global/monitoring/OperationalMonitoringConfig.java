package com.pabom.backend.global.monitoring;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

@Configuration(proxyBeanMethods = false)
class OperationalMonitoringConfig {

    private static final String REPORTED = OperationalMonitoringConfig.class.getName() + ".REPORTED";

    private final ApplicationContext application;
    private final AtomicBoolean ready = new AtomicBoolean();

    OperationalMonitoringConfig(ApplicationContext application) {
        this.application = application;
    }

    @Bean
    FilterRegistrationBean<Filter> operationalHttpEvents() {
        FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>(
                (rawRequest, rawResponse, chain) -> {
                    HttpServletRequest request = (HttpServletRequest) rawRequest;
                    HttpServletResponse response = (HttpServletResponse) rawResponse;
                    chain.doFilter(request, response);
                    int status = response.getStatus();
                    if (status >= 400 && !request.isAsyncStarted() && request.getAttribute(REPORTED) == null) {
                        Throwable failure = request.getAttribute(RequestDispatcher.ERROR_EXCEPTION)
                                instanceof Throwable error ? error : null;
                        if (OperationalEvents.httpCompleted(request, status, failure)) {
                            request.setAttribute(REPORTED, Boolean.TRUE);
                        }
                    }
                });
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR);
        registration.setAsyncSupported(true);
        return registration;
    }

    @EventListener
    void ready(ApplicationReadyEvent event) {
        if (event.getApplicationContext() == application && ready.compareAndSet(false, true)) {
            OperationalEvents.applicationReady();
        }
    }

    @Order(Ordered.HIGHEST_PRECEDENCE)
    @EventListener
    void shutdown(ContextClosedEvent event) {
        if (event.getApplicationContext() == application && ready.compareAndSet(true, false)) {
            OperationalEvents.shutdownStarted();
        }
    }
}
