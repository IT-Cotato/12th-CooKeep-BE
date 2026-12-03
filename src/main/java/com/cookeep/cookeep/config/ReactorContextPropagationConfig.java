package com.cookeep.cookeep.config;

import com.cookeep.cookeep.common.logging.TraceIdFilter;
import io.micrometer.context.ContextRegistry;
import io.micrometer.context.integration.Slf4jThreadLocalAccessor;
import jakarta.annotation.PostConstruct;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Hooks;

/**
 * WebClient 응답은 요청 스레드가 아닌 Netty 스레드에서 처리되어 MDC(traceId)가 사라진다.
 * MDC의 traceId를 Reactor 컨텍스트로 옮기고(contextCapture), 각 연산자 실행 시 다시 복원하도록 설정한다.
 */
@Configuration
public class ReactorContextPropagationConfig {

    @PostConstruct
    void enableContextPropagation() {
        ContextRegistry.getInstance()
                .registerThreadLocalAccessor(new Slf4jThreadLocalAccessor(TraceIdFilter.TRACE_ID_KEY));
        Hooks.enableAutomaticContextPropagation();
    }
}
