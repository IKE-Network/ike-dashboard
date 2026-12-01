package network.ike.dashboard.app;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The dashboard reads Nexus's asset search as Nexus writes it, keeping the newest deploy of each store
 * and protobuf.
 * The record is the one Nexus returned for pizza-kb on 2026-10-24, shortened.
 */
class NexusCatalogTest {

    private static final String PAGE = """
            {
              "items" : [ {
                "downloadUrl" : "https://nexus.tinkar.org/repository/ike-restricted-snapshots/network/ike/data/pizza-kb/20250627.1-SNAPSHOT/pizza-kb-20250627.1-20261016.153228-1-rkb.zip",
                "path" : "/network/ike/data/pizza-kb/20250627.1-SNAPSHOT/pizza-kb-20250627.1-20261016.153228-1-rkb.zip",
                "repository" : "ike-restricted-snapshots",
                "checksum" : { "sha1" : "be50a7c67e80f979749513943a4e51b8bea6e828" },
                "lastModified" : "2026-10-16T15:32:40.775+00:00",
                "lastDownloaded" : null,
                "fileSize" : 1795725,
                "maven2" : { "classifier" : "rkb", "extension" : "zip", "artifactId" : "pizza-kb",
                             "version" : "20250627.1-20261016.153228-1", "groupId" : "network.ike.data" }
              }, {
                "path" : "/network/ike/data/pizza-kb/20250627.1-SNAPSHOT/pizza-kb-20250627.1-20261016.153228-1-reasoned-pb.zip",
                "repository" : "ike-restricted-snapshots",
                "lastModified" : "2026-10-16T15:32:41.000+00:00",
                "fileSize" : 99,
                "maven2" : { "classifier" : "reasoned-pb", "extension" : "zip", "artifactId" : "pizza-kb",
                             "version" : "20250627.1-20261016.153228-1", "groupId" : "network.ike.data" }
              } ],
              "continuationToken" : "8a2f\\u0031"
            }
            """;

    @Test
    void aPageReadsAsTheStoresAndProtobufsOnIt() {
        NexusCatalog.Page page = NexusCatalog.parse(PAGE);

        Coordinate pizza = new Coordinate("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT");
        assertThat(page.offers()).containsExactly(
                new NexusCatalog.Offer(pizza, "rkb", 1_795_725, Instant.parse("2026-10-16T15:32:40.775Z"),
                        "ike-restricted-snapshots"),
                new NexusCatalog.Offer(pizza, "reasoned-pb", 99, Instant.parse("2026-10-16T15:32:41Z"),
                        "ike-restricted-snapshots"));
        assertThat(page.offers()).extracting(NexusCatalog.Offer::label, NexusCatalog.Offer::store).containsExactly(
                org.assertj.core.groups.Tuple.tuple("Rocks", true),
                org.assertj.core.groups.Tuple.tuple("protobuf, reasoned", false));
        assertThat(page.continuationToken()).contains("8a2f1");
    }

    @Test
    void descriptorsAndIconsAreReadAtTheirArtifactsBaseVersion() {
        String answer = """
                {
                  "items" : [ {
                    "downloadUrl" : "https://nexus.tinkar.org/repository/ike-restricted-snapshots/network/ike/data/pizza-kb/20250627.1-SNAPSHOT/pizza-kb-20250627.1-20261024.140000-8-kb-descriptor.properties",
                    "path" : "/network/ike/data/pizza-kb/20250627.1-SNAPSHOT/pizza-kb-20250627.1-20261024.140000-8-kb-descriptor.properties",
                    "lastModified" : "2026-10-24T14:00:10.000+00:00",
                    "maven2" : { "classifier" : "kb-descriptor", "extension" : "properties", "artifactId" : "pizza-kb",
                                 "version" : "20250627.1-20261024.140000-8", "groupId" : "network.ike.data" }
                  }, {
                    "downloadUrl" : "https://nexus.tinkar.org/repository/ike-restricted-snapshots/network/ike/data/pizza-kb/20250627.1-SNAPSHOT/pizza-kb-20250627.1-20261024.140000-8-kb-descriptor.properties.sha1",
                    "path" : "/network/ike/data/pizza-kb/20250627.1-SNAPSHOT/pizza-kb-20250627.1-20261024.140000-8-kb-descriptor.properties.sha1",
                    "maven2" : { "classifier" : "kb-descriptor", "extension" : "properties.sha1", "artifactId" : "pizza-kb",
                                 "version" : "20250627.1-20261024.140000-8", "groupId" : "network.ike.data" }
                  } ]
                }
                """;

        assertThat(NexusCatalog.parseAttachments(answer, "kb-descriptor", "properties")).containsExactly(new NexusCatalog.Attachment(
                new Coordinate("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT"),
                java.net.URI.create("https://nexus.tinkar.org/repository/ike-restricted-snapshots/network/ike/data/pizza-kb/20250627.1-SNAPSHOT/pizza-kb-20250627.1-20261024.140000-8-kb-descriptor.properties"),
                Instant.parse("2026-10-24T14:00:10Z")));
        assertThat(NexusCatalog.parseAttachments(answer, "icon", "png")).isEmpty();
    }

    @Test
    void onlyKnowledgeBasesWithADescriptorAtASupportedLevelAreOffered() {
        String levelOne = "descriptorLevel=1\ngroupId=network.ike.data\nartifactId=pizza-kb\nversion=20250627.1-SNAPSHOT\n"
                + "displayName=Pizza Knowledge Base\nlayout=spined-64\nentityFormat=3\nassembledAt=2026-10-24T14\\:05\\:03Z\n"
                + "access=restricted\nicon=META-INF/ike/icon.png\n";
        Coordinate pizza = new Coordinate("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT");
        Coordinate other = new Coordinate("network.ike.data", "other-kb", "1-SNAPSHOT");

        assertThat(NexusCatalog.describedBy(levelOne.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)))
                .map(KnowledgeBaseDescriptor::displayName).contains("Pizza Knowledge Base");
        assertThat(NexusCatalog.describedBy(levelOne.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)))
                .flatMap(KnowledgeBaseDescriptor::collection).as("optional at level 1").isEmpty();
        assertThat(NexusCatalog.describedBy((levelOne + "collection=SOLOR\n").getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)))
                .hasValueSatisfying(descriptor -> {
                    assertThat(descriptor.collection()).contains("SOLOR");
                    assertThat(descriptor.inCollection(java.util.Set.of("solor"))).as("matched without regard to case").isTrue();
                    assertThat(descriptor.inCollection(java.util.Set.of())).isFalse();
                });
        assertThat(NexusCatalog.describedBy(levelOne.replace("descriptorLevel=1", "descriptorLevel=9")
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1))).isEmpty();
        NexusCatalog.Offer described = new NexusCatalog.Offer(pizza, "rkb", 1, Instant.EPOCH, "r");
        NexusCatalog.Offer undescribed = new NexusCatalog.Offer(other, "rkb", 1, Instant.EPOCH, "r");
        NexusCatalog.Catalog catalog = NexusCatalog.Catalog.of(List.of(described, undescribed), Map.of(pizza,
                new NexusCatalog.Described(NexusCatalog.describedBy(levelOne.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1))
                        .orElseThrow(), new byte[] {1})));
        assertThat(catalog.offers()).containsExactly(described);
    }

    @Test
    void theNewestDeployOfEachStoreIsKept() {
        Coordinate pizza = new Coordinate("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT");
        NexusCatalog.Offer older = new NexusCatalog.Offer(pizza, "rkb", 1, Instant.parse("2026-10-16T15:32:40Z"), "r");
        NexusCatalog.Offer newer = new NexusCatalog.Offer(pizza, "rkb", 2, Instant.parse("2026-10-24T00:19:42Z"), "r");
        NexusCatalog.Offer spined = new NexusCatalog.Offer(pizza, "reasoned-sa", 3, Instant.parse("2026-10-24T00:19:43Z"), "r");

        assertThat(NexusCatalog.newest(List.of(spined, older, newer))).containsExactly(newer, spined);
    }

    @Test
    void searchGoesToTheServerOfTheRepository() {
        assertThat(NexusCatalog.searchUri(RepositoryAccess.RESTRICTED_URL, Map.of("group", "network.ike.data")))
                .hasToString("https://nexus.tinkar.org/service/rest/v1/search/assets?group=network.ike.data");
    }

    @Test
    void aSearchIsLimitedToTheRepositoryTheDashboardReadsThrough() {
        assertThat(NexusCatalog.repositoryName(RepositoryAccess.RESTRICTED_URL)).contains("ike-restricted");
        assertThat(NexusCatalog.repositoryName("https://nexus.example/nexus/repository/kb-group")).contains("kb-group");
        assertThat(NexusCatalog.repositoryName("https://repo.example/maven2/")).as("not a Nexus repository address").isEmpty();
        assertThat(NexusCatalog.repositoryName("not an address")).isEmpty();

        RepositoryAccess restricted = new RepositoryAccess(RepositoryAccess.RESTRICTED_URL, "ike-restricted", Optional.empty());
        assertThat(NexusCatalog.query(restricted, Optional.empty(), "kb-descriptor", "properties")).as("every group")
                .containsExactly(Map.entry("repository", "ike-restricted"), Map.entry("maven.extension", "properties"),
                        Map.entry("maven.classifier", "kb-descriptor"));
        assertThat(NexusCatalog.query(new RepositoryAccess("https://repo.example/maven2/", "other", Optional.empty()),
                Optional.of("org.example.kb"), "rkb", "zip")).as("no repository named, so the whole server")
                .containsExactly(Map.entry("group", "org.example.kb"), Map.entry("maven.extension", "zip"),
                        Map.entry("maven.classifier", "rkb"));
    }

    @Test
    void theGroupsAskedAboutAreTheUsualOneAndEachADescriptorWasFoundIn() {
        NexusCatalog.Attachment heart = new NexusCatalog.Attachment(new Coordinate("org.example.kb", "heart-kb", "1-SNAPSHOT"),
                URI.create("https://nexus.example/heart"), Instant.EPOCH);
        NexusCatalog.Attachment starter = new NexusCatalog.Attachment(new Coordinate("network.ike.foundation", "ike-kb", "1-SNAPSHOT"),
                URI.create("https://nexus.example/ike"), Instant.EPOCH);
        NexusCatalog.Attachment pizza = new NexusCatalog.Attachment(new Coordinate(NexusCatalog.GROUP, "pizza-kb", "1-SNAPSHOT"),
                URI.create("https://nexus.example/pizza"), Instant.EPOCH);

        assertThat(NexusCatalog.groups(List.of(heart, starter, pizza, heart)))
                .containsExactly("network.ike.data", "network.ike.foundation", "org.example.kb");
        assertThat(NexusCatalog.groups(List.of())).as("with no descriptor anywhere, the usual group still").containsExactly("network.ike.data");
    }

    /**
     * A knowledge base is found by its descriptor under whatever group it deploys, and a zip is never
     * asked for without a group. A {@link HttpServer} stands in for Nexus: it answers the asset search
     * as Nexus does, by repository, group, extension and classifier, and serves the files.
     */
    @Test
    void aKnowledgeBaseInAnyGroupIsFoundByItsDescriptorAndZipsAreAskedForGroupByGroup() throws Exception {
        List<Map<String, String>> asked = new CopyOnWriteArrayList<>();
        HttpServer nexus = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String base = "http://127.0.0.1:" + nexus.getAddress().getPort();
        List<Asset> assets = List.of(
                new Asset("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT", "kb-descriptor", "properties"),
                new Asset("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT", "icon", "png"),
                new Asset("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT", "rkb", "zip"),
                new Asset("network.ike.data", "undescribed-kb", "1-SNAPSHOT", "rkb", "zip"),
                new Asset("org.example.kb", "heart-kb", "1-SNAPSHOT", "kb-descriptor", "properties"),
                new Asset("org.example.kb", "heart-kb", "1-SNAPSHOT", "icon", "png"),
                new Asset("org.example.kb", "heart-kb", "1-SNAPSHOT", "rkb", "zip"),
                new Asset("org.example.kb", "heart-kb", "1-SNAPSHOT", "reasoned-pb", "zip"),
                new Asset("dev.ikm.tinkar.data", "old-archive", "1-SNAPSHOT", "reasoned-sa", "zip"));
        nexus.createContext("/service/rest/v1/search/assets", exchange -> {
            Map<String, String> query = new LinkedHashMap<>();
            for (String pair : exchange.getRequestURI().getRawQuery().split("&")) {
                String[] parts = pair.split("=", 2);
                query.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
            }
            asked.add(query);
            String items = assets.stream()
                    .filter(asset -> query.get("repository").equals("ike-restricted"))
                    .filter(asset -> !query.containsKey("group") || query.get("group").equals(asset.groupId()))
                    .filter(asset -> query.get("maven.extension").equals(asset.extension())
                            && query.get("maven.classifier").equals(asset.classifier()))
                    .map(asset -> asset.json(base)).collect(Collectors.joining(","));
            respond(exchange, ("{\"items\":[" + items + "],\"continuationToken\":null}").getBytes(StandardCharsets.UTF_8));
        });
        nexus.createContext("/repository/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            Optional<Asset> found = assets.stream().filter(asset -> path.equals("/repository/hosted" + asset.path())).findFirst();
            if (found.isEmpty()) {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            } else {
                respond(exchange, found.get().extension().equals("properties")
                        ? found.get().descriptor().getBytes(StandardCharsets.ISO_8859_1) : new byte[] {1, 2, 3});
            }
        });
        nexus.start();
        try {
            RepositoryAccess access = new RepositoryAccess(base + "/repository/ike-restricted/", "ike-restricted", Optional.empty());
            Coordinate pizza = new Coordinate("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT");
            Coordinate heart = new Coordinate("org.example.kb", "heart-kb", "1-SNAPSHOT");

            NexusCatalog.Catalog catalog = NexusCatalog.catalog(HttpClient.newHttpClient(), access);

            assertThat(catalog.described().keySet()).containsExactlyInAnyOrder(pizza, heart);
            assertThat(catalog.described().get(heart).descriptor().displayName()).isEqualTo("heart-kb, described");
            assertThat(catalog.offers()).extracting(NexusCatalog.Offer::coordinate, NexusCatalog.Offer::classifier)
                    .as("the stores and protobufs of the described knowledge bases, in both groups")
                    .containsExactly(tuple(heart, "rkb"), tuple(heart, "reasoned-pb"), tuple(pizza, "rkb"));
            assertThat(asked).as("only what the dashboard can download through its repository")
                    .allSatisfy(query -> assertThat(query).containsEntry("repository", "ike-restricted"));
            assertThat(asked).filteredOn(query -> !query.containsKey("group")).as("only the descriptors are asked for in every group")
                    .singleElement().satisfies(query -> assertThat(query).containsEntry("maven.classifier", "kb-descriptor"));
            assertThat(asked).filteredOn(query -> query.get("maven.extension").equals("zip"))
                    .extracting(query -> query.get("group")).as("zips group by group, never where no knowledge base describes itself")
                    .containsOnly("network.ike.data", "org.example.kb");

            assertThat(NexusCatalog.list(HttpClient.newHttpClient(), access)).extracting(offer -> offer.coordinate().artifactId())
                    .as("the stores of those groups, described or not").containsOnly("heart-kb", "pizza-kb", "undescribed-kb");
        } finally {
            nexus.stop(0);
        }
    }

    private static void respond(HttpExchange exchange, byte[] body) throws IOException {
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    /** One file Nexus serves, as its search describes it. */
    private record Asset(String groupId, String artifactId, String baseVersion, String classifier, String extension) {

        String path() {
            return "/" + groupId.replace('.', '/') + "/" + artifactId + "/" + baseVersion + "/" + artifactId + "-"
                    + baseVersion.replace("-SNAPSHOT", "") + "-20261130.224249-7-" + classifier + "." + extension;
        }

        String json(String base) {
            return """
                    {"downloadUrl":"%s/repository/hosted%s","path":"%s","repository":"hosted",
                     "lastModified":"2026-11-30T22:45:16.945+00:00","fileSize":268,
                     "maven2":{"classifier":"%s","extension":"%s","artifactId":"%s","version":"%s","groupId":"%s"}}
                    """.formatted(base, path(), path(), classifier, extension, artifactId,
                    baseVersion.replace("-SNAPSHOT", "") + "-20261130.224249-7", groupId);
        }

        String descriptor() {
            return "descriptorLevel=1\ngroupId=" + groupId + "\nartifactId=" + artifactId + "\nversion=" + baseVersion
                    + "\ndisplayName=" + artifactId + ", described\nlayout=rocks\nentityFormat=3\n"
                    + "assembledAt=2026-11-30T22\\:43\\:35Z\naccess=restricted\nicon=META-INF/ike/icon.png\n";
        }
    }
}
