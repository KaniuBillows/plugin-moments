package run.halo.moments;

import static org.springframework.web.reactive.function.server.RequestPredicates.GET;
import static org.springframework.web.reactive.function.server.RouterFunctions.route;
import static run.halo.app.theme.router.PageUrlUtils.totalPage;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.HandlerFunction;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;
import run.halo.app.plugin.ReactiveSettingFetcher;
import run.halo.app.theme.TemplateNameResolver;
import run.halo.app.theme.router.PageUrlUtils;
import run.halo.app.theme.router.UrlContextListResult;
import run.halo.moments.finders.MomentFinder;
import run.halo.moments.vo.MomentVo;


/**
 * Provides a <code>/moments</code> route for the topic end to handle routing.
 * Topic should contain a <code>moments.html</code> file.
 * <p>
 * In order to handle pagination, an additional /moments/page/{page} route has been adapted.
 * </p>
 *
 * @author LIlGG
 * @since 1.0.0
 */
@Component
@RequiredArgsConstructor
public class MomentRouter {
    private static final String TAG_PARAM = "tag";
    private final MomentFinder momentFinder;
    private final ReactiveSettingFetcher settingFetcher;
    private final TemplateNameResolver templateNameResolver;

    private final TemplateNameResolver templateNameResolver;

    @Bean
    RouterFunction<ServerResponse> momentRouterFunction() {
        return route(GET("/moments").or(GET("/moments/page/{page:\\d+}")), handlerFunction())
            .andRoute(GET("/moments/{momentName:\\S+}"), handlerMomentDefault())
            .andRoute(GET("/moments-page"), handlerExclusivePage());
    }

    private HandlerFunction<ServerResponse> handlerMomentDefault() {
        return request -> {
            String momentName = request.pathVariable("momentName");
            var model = Map.of("moment", momentFinder.get(momentName),
                ModelConst.TEMPLATE_ID, "moment",
                "title", getMomentTitle());
            return templateNameResolver.resolveTemplateNameOrDefault(request.exchange(), "moment")
                .flatMap(templateName -> ServerResponse.ok().render(templateName, model));
        };
    }

    private HandlerFunction<ServerResponse> handlerFunction() {
        return request -> {
            var model = Map.of("moments", momentList(request),
                ModelConst.TEMPLATE_ID, "moments",
                "tags", getHiddenTags().flatMapMany(momentFinder::listAllTagsExcluding),
                "title", getMomentTitle());
            return templateNameResolver.resolveTemplateNameOrDefault(request.exchange(), "moments")
                .flatMap(templateName -> ServerResponse.ok().render(templateName, model));
        };
    }

    /**
     * Handler for the exclusive moments page (/moments-page).
     * Supports URL parameter ?tag=xxx to override the configured tag.
     * Priority: URL param > configured exclusivePageTag.
     */
    private HandlerFunction<ServerResponse> handlerExclusivePage() {
        return request -> {
            // URL parameter ?tag=xxx takes priority
            Optional<String> urlTag = request.queryParam("tag")
                .filter(StringUtils::isNotBlank);

            return settingFetcher.get("exclusivePage")
                .flatMap(setting -> {
                    String configuredTag = setting.get("exclusivePageTag").asText("");
                    int pageSize = setting.get("exclusivePageSize").asInt(20);
                    String defaultSort = setting.get("exclusivePageSort").asText("desc");

                    // Use URL tag if present, otherwise fall back to configured tag
                    String tag = urlTag.orElse(configuredTag);

                    if (StringUtils.isBlank(tag)) {
                        Map<String, Object> model = new HashMap<>();
                        model.put("configMissing", true);
                        model.put("pageTitle", "瞬间");
                        model.put(ModelConst.TEMPLATE_ID, "moments-page");
                        return templateNameResolver
                            .resolveTemplateNameOrDefault(
                                request.exchange(), "moments-page")
                            .flatMap(tmpl ->
                                ServerResponse.ok().render(tmpl, model));
                    }

                    String sortDir = request.queryParam("sort").orElse(defaultSort);
                    int page = NumberUtils.toInt(
                        request.queryParam("page").orElse("1"), 1);

                    Map<String, Object> model = new HashMap<>();
                    model.put("configMissing", false);
                    model.put("tag", tag);
                    model.put("pageTitle", tag);
                    model.put("sortDir", sortDir);
                    model.put("page", page);
                    model.put("size", pageSize);
                    model.put(ModelConst.TEMPLATE_ID, "moments-page");
                    return templateNameResolver
                        .resolveTemplateNameOrDefault(
                            request.exchange(), "moments-page")
                        .flatMap(tmpl ->
                            ServerResponse.ok().render(tmpl, model));
                })
                .switchIfEmpty(Mono.defer(() -> {
                    // No settings at all — still check URL tag
                    String tag = urlTag.orElse("");
                    if (StringUtils.isBlank(tag)) {
                        Map<String, Object> model = new HashMap<>();
                        model.put("configMissing", true);
                        model.put("pageTitle", "瞬间");
                        model.put(ModelConst.TEMPLATE_ID, "moments-page");
                        return templateNameResolver
                            .resolveTemplateNameOrDefault(
                                request.exchange(), "moments-page")
                            .flatMap(tmpl ->
                                ServerResponse.ok().render(tmpl, model));
                    }

                    String sortDir = request.queryParam("sort").orElse("desc");
                    int page = NumberUtils.toInt(
                        request.queryParam("page").orElse("1"), 1);

                    Map<String, Object> model = new HashMap<>();
                    model.put("configMissing", false);
                    model.put("tag", tag);
                    model.put("pageTitle", tag);
                    model.put("sortDir", sortDir);
                    model.put("page", page);
                    model.put("size", 20);
                    model.put(ModelConst.TEMPLATE_ID, "moments-page");
                    return templateNameResolver
                        .resolveTemplateNameOrDefault(
                            request.exchange(), "moments-page")
                        .flatMap(tmpl ->
                            ServerResponse.ok().render(tmpl, model));
                }));
        };
    }

    Mono<String> getMomentTitle() {
        return this.settingFetcher.get("base")
            .map(setting -> setting.get("title").asText("瞬间"))
            .defaultIfEmpty("瞬间");
    }

    /**
     * Get hidden tags from base settings.
     */
    Mono<List<String>> getHiddenTags() {
        return this.settingFetcher.get("base")
            .map(setting -> {
                String hiddenTagsStr = setting.get("hiddenTags").asText("");
                if (StringUtils.isBlank(hiddenTagsStr)) {
                    return Collections.<String>emptyList();
                }
                return Arrays.stream(hiddenTagsStr.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
            })
            .defaultIfEmpty(Collections.emptyList());
    }

    private Mono<UrlContextListResult<MomentVo>> momentList(ServerRequest request) {
        String path = request.path();
        String tagVal = request.queryParam(TAG_PARAM)
            .filter(StringUtils::isNotBlank)
            .orElse(null);
        int pageNum = pageNumInPathVariable(request);
        String tag = tagPathQueryParam(request);
        return Mono.zip(
            this.settingFetcher.get("base")
                .map(item -> item.get("pageSize").asInt(10))
                .defaultIfEmpty(10),
            getHiddenTags()
        ).flatMap(tuple -> {
            int pageSize = tuple.getT1();
            List<String> hiddenTags = tuple.getT2();
            return momentFinder.listByTagExcluding(pageNum, pageSize, tag, hiddenTags)
                .map(list -> new UrlContextListResult.Builder<MomentVo>()
                    .listResult(list)
                    .nextUrl(appendTagParamIfPresent(
                        PageUrlUtils.nextPageUrl(path, totalPage(list)), tagVal)
                    )
                    .prevUrl(appendTagParamIfPresent(PageUrlUtils.prevPageUrl(path), tagVal))
                    .build()
                );
        });
    }

    String appendTagParamIfPresent(String uriString, String tagValue) {
        return UriComponentsBuilder.fromUriString(uriString)
            .queryParamIfPresent(TAG_PARAM, Optional.ofNullable(tagValue))
            .build()
            .toString();
    }

    private int pageNumInPathVariable(ServerRequest request) {
        String page = request.pathVariables().get("page");
        return NumberUtils.toInt(page, 1);
    }

    private String tagPathQueryParam(ServerRequest request) {
        return request.queryParam(TAG_PARAM).orElse(null);
    }
}
