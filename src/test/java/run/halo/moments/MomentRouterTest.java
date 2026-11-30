package run.halo.moments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.function.server.RenderingResponse;
import org.springframework.web.reactive.function.server.ServerRequest;
import reactor.core.publisher.Mono;
import run.halo.app.extension.ListResult;
import run.halo.app.plugin.ReactiveSettingFetcher;
import run.halo.app.theme.TemplateNameResolver;
import run.halo.moments.finders.MomentFinder;

@ExtendWith(MockitoExtension.class)
class MomentRouterTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Mock
    MomentFinder momentFinder;

    @Mock
    ReactiveSettingFetcher settingFetcher;

    @Mock
    TemplateNameResolver templateNameResolver;

    @InjectMocks
    MomentRouter router;

    @Test
    void shouldBuildExclusivePageUrlsCorrectly() {
        assertThat(MomentRouter.buildExclusivePageUrl(null, "desc", null))
            .isEqualTo("/moments-page?sort=desc");
        assertThat(MomentRouter.buildExclusivePageUrl(null, "asc", 1))
            .isEqualTo("/moments-page?sort=asc");
        assertThat(MomentRouter.buildExclusivePageUrl(null, "asc", 2))
            .isEqualTo("/moments-page?sort=asc&page=2");
        assertThat(MomentRouter.buildExclusivePageUrl("人来人往", "desc", 3))
            .isEqualTo("/moments-page?tag=%E4%BA%BA%E6%9D%A5%E4%BA%BA%E5%BE%80&sort=desc&page=3");
    }

    @Test
    void shouldNormalizeSortDirAndPageSize() {
        assertThat(MomentRouter.normalizeSortDir("asc")).isEqualTo("asc");
        assertThat(MomentRouter.normalizeSortDir("ASC")).isEqualTo("asc");
        assertThat(MomentRouter.normalizeSortDir("desc")).isEqualTo("desc");
        assertThat(MomentRouter.normalizeSortDir("invalid")).isEqualTo("desc");
        assertThat(MomentRouter.normalizeSortDir(null)).isEqualTo("desc");

        assertThat(MomentRouter.normalizePageSize(15)).isEqualTo(15);
        assertThat(MomentRouter.normalizePageSize(0)).isEqualTo(20);
        assertThat(MomentRouter.normalizePageSize(-5)).isEqualTo(20);
    }

    @Test
    void shouldHandleMissingHiddenTagsFieldWithoutNpe() {
        var baseNode = OBJECT_MAPPER.createObjectNode().put("title", "瞬间");
        when(settingFetcher.get("base")).thenReturn(Mono.just(baseNode));

        assertThat(router.getHiddenTags().block()).isEmpty();
    }

    @Test
    void shouldParseHiddenTags() {
        var baseNode = OBJECT_MAPPER.createObjectNode().put("hiddenTags", " 人来人往 , 日常记录 ,, ");
        when(settingFetcher.get("base")).thenReturn(Mono.just(baseNode));

        assertThat(router.getHiddenTags().block()).containsExactly("人来人往", "日常记录");
    }

    @Test
    void shouldRenderExclusivePageWithConfiguredTag() {
        var settingNode = OBJECT_MAPPER.createObjectNode()
            .put("exclusivePageTag", "人来人往")
            .put("exclusivePageSize", 15)
            .put("exclusivePageSort", "asc");
        when(settingFetcher.get("exclusivePage")).thenReturn(Mono.just(settingNode));
        when(momentFinder.list(anyMap())).thenReturn(Mono.just(ListResult.emptyResult()));
        when(templateNameResolver.resolveTemplateNameOrDefault(any(), eq("moments-page")))
            .thenReturn(Mono.just("plugin:PluginMoments:moments-page"));

        var request = mockGetRequest("/moments-page", Map.of());
        var handler = router.momentRouterFunction().route(request).block();
        assertThat(handler).isNotNull();

        var response = handler.handle(request).block();
        assertThat(response).isInstanceOf(RenderingResponse.class);
        var rendering = (RenderingResponse) response;
        assertThat(rendering.name()).isEqualTo("plugin:PluginMoments:moments-page");
        assertThat(rendering.model())
            .containsEntry("configMissing", false)
            .containsEntry("tag", "人来人往")
            .containsEntry("pageTitle", "人来人往")
            .containsEntry("sortDir", "asc")
            .containsEntry("page", 1)
            .containsEntry("size", 15)
            .containsEntry("sortDescUrl", "/moments-page?sort=desc")
            .containsEntry("sortAscUrl", "/moments-page?sort=asc")
            .containsKey("moments");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(momentFinder).list(captor.capture());
        assertThat(captor.getValue())
            .containsEntry("page", 1)
            .containsEntry("size", 15)
            .containsEntry("tagName", "人来人往")
            .containsEntry("sort", List.of("spec.releaseTime,asc"));
    }

    @Test
    void shouldRenderConfigMissingWhenNoTagConfiguredOrProvided() {
        when(settingFetcher.get("exclusivePage")).thenReturn(Mono.empty());
        when(templateNameResolver.resolveTemplateNameOrDefault(any(), eq("moments-page")))
            .thenReturn(Mono.just("plugin:PluginMoments:moments-page"));

        var request = mockGetRequest("/moments-page", Map.of());
        var handler = router.momentRouterFunction().route(request).block();
        assertThat(handler).isNotNull();

        var response = handler.handle(request).block();
        assertThat(response).isInstanceOf(RenderingResponse.class);
        var rendering = (RenderingResponse) response;
        assertThat(rendering.model())
            .containsEntry("configMissing", true)
            .containsEntry("pageTitle", "瞬间");
    }

    @Test
    void shouldPreferUrlTagOverConfiguredTagAndPreserveInLinks() {
        var settingNode = OBJECT_MAPPER.createObjectNode()
            .put("exclusivePageTag", "默认标签");
        when(settingFetcher.get("exclusivePage")).thenReturn(Mono.just(settingNode));
        when(momentFinder.list(anyMap())).thenReturn(Mono.just(ListResult.emptyResult()));
        when(templateNameResolver.resolveTemplateNameOrDefault(any(), eq("moments-page")))
            .thenReturn(Mono.just("plugin:PluginMoments:moments-page"));

        var request = mockGetRequest("/moments-page",
            Map.of("tag", "demo", "sort", "asc", "page", "2"));
        var handler = router.momentRouterFunction().route(request).block();
        assertThat(handler).isNotNull();

        var response = handler.handle(request).block();
        assertThat(response).isInstanceOf(RenderingResponse.class);
        var rendering = (RenderingResponse) response;
        assertThat(rendering.model())
            .containsEntry("tag", "demo")
            .containsEntry("urlTag", "demo")
            .containsEntry("sortDescUrl", "/moments-page?tag=demo&sort=desc")
            .containsEntry("sortAscUrl", "/moments-page?tag=demo&sort=asc")
            .containsEntry("prevPageUrl", "/moments-page?tag=demo&sort=asc")
            .containsEntry("nextPageUrl", "/moments-page?tag=demo&sort=asc&page=3");
    }

    private static ServerRequest mockGetRequest(String path, Map<String, String> queryParams) {
        var mockHttpRequest = MockServerHttpRequest.method(HttpMethod.GET, path).build();
        var exchange = MockServerWebExchange.from(mockHttpRequest);
        var request = Mockito.mock(ServerRequest.class);
        when(request.method()).thenReturn(HttpMethod.GET);
        when(request.requestPath()).thenReturn(mockHttpRequest.getPath());
        when(request.exchange()).thenReturn(exchange);
        when(request.queryParam(any())).thenAnswer(inv ->
            Optional.ofNullable(queryParams.get(inv.<String>getArgument(0))));
        return request;
    }
}
