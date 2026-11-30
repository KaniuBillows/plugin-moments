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
    private static final String EXCLUSIVE_PAGE_PATH = "/moments-page";
    private static final int DEFAULT_EXCLUSIVE_PAGE_SIZE = 20;

    private final MomentFinder momentFinder;

    private final ReactiveSettingFetcher settingFetcher;

    private final TemplateNameResolver templateNameResolver;

    @Bean
    RouterFunction<ServerResponse> momentRouterFunction() {
        return route(GET("/moments").or(GET("/moments/page/{page:\\d+}")), handlerFunction())
            .andRoute(GET("/moments/{momentName:\\S+}"), handlerMomentDefault())
            .andRoute(GET(EXCLUSIVE_PAGE_PATH), handlerExclusivePage());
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
            Optional<String> urlTag = request.queryParam(TAG_PARAM)
                .map(String::trim)
                .filter(StringUtils::isNotBlank);

            return settingFetcher.get("exclusivePage")
                .flatMap(setting -> {
                    String configuredTag = setting.path("exclusivePageTag").asText("").trim();
                    int pageSize = normalizePageSize(
                        setting.path("exclusivePageSize").asInt(DEFAULT_EXCLUSIVE_PAGE_SIZE));
                    String defaultSort = normalizeSortDir(
                        setting.path("exclusivePageSort").asText("desc"));
                    String tag = urlTag.orElse(configuredTag);
                    return renderExclusivePage(request, tag, urlTag.orElse(null), pageSize,
                        defaultSort);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String tag = urlTag.orElse("");
                    return renderExclusivePage(request, tag, urlTag.orElse(null),
                        DEFAULT_EXCLUSIVE_PAGE_SIZE, "desc");
                }));
        };
    }

    private Mono<ServerResponse> renderExclusivePage(ServerRequest request, String tag,
                                                     String urlTag, int pageSize,
                                                     String defaultSort) {
        Map<String, Object> model = new HashMap<>();
        model.put(ModelConst.TEMPLATE_ID, "moments-page");

        if (StringUtils.isBlank(tag)) {
            model.put("configMissing", true);
            model.put("pageTitle", "瞬间");
            return templateNameResolver.resolveTemplateNameOrDefault(request.exchange(),
                    "moments-page")
                .flatMap(tmpl -> ServerResponse.ok().render(tmpl, model));
        }

        String sortDir = request.queryParam("sort")
            .map(MomentRouter::normalizeSortDir)
            .orElse(defaultSort);
        int page = Math.max(1, NumberUtils.toInt(request.queryParam("page").orElse("1"), 1));

        Map<String, Object> queryParams = Map.of(
            "page", page,
            "size", pageSize,
            "tagName", tag,
            "sort", List.of("spec.releaseTime," + sortDir)
        );

        model.put("configMissing", false);
        model.put("tag", tag);
        model.put("urlTag", urlTag);
        model.put("pageTitle", tag);
        model.put("sortDir", sortDir);
        model.put("page", page);
        model.put("size", pageSize);
        model.put("sortDescUrl", buildExclusivePageUrl(urlTag, "desc", null));
        model.put("sortAscUrl", buildExclusivePageUrl(urlTag, "asc", null));
        model.put("prevPageUrl", page > 1 ? buildExclusivePageUrl(urlTag, sortDir, page - 1) : "");
        model.put("nextPageUrl", buildExclusivePageUrl(urlTag, sortDir, page + 1));
        model.put("moments", momentFinder.list(queryParams));

        return templateNameResolver.resolveTemplateNameOrDefault(request.exchange(),
                "moments-page")
            .flatMap(tmpl -> ServerResponse.ok().render(tmpl, model));
    }

    static String buildExclusivePageUrl(String urlTag, String sortDir, Integer page) {
        return UriComponentsBuilder.fromPath(EXCLUSIVE_PAGE_PATH)
            .queryParamIfPresent(TAG_PARAM, Optional.ofNullable(urlTag)
                .filter(StringUtils::isNotBlank))
            .queryParam("sort", sortDir)
            .queryParamIfPresent("page", Optional.ofNullable(page).filter(p -> p > 1))
            .build()
            .encode()
            .toUriString();
    }

    static String normalizeSortDir(String sort) {
        return "asc".equalsIgnoreCase(StringUtils.trim(sort)) ? "asc" : "desc";
    }

    static int normalizePageSize(int pageSize) {
        return pageSize > 0 ? pageSize : DEFAULT_EXCLUSIVE_PAGE_SIZE;
    }

    Mono<String> getMomentTitle() {
        return this.settingFetcher.get("base")
            .map(setting -> setting.path("title").asText("瞬间"))
            .defaultIfEmpty("瞬间");
    }

    /**
     * Get hidden tags from base settings.
     */
    Mono<List<String>> getHiddenTags() {
        return this.settingFetcher.get("base")
            .map(setting -> {
                String hiddenTagsStr = setting.path("hiddenTags").asText("");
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
                .map(item -> item.path("pageSize").asInt(10))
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
