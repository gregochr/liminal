package org.gregochr.liminal.homecontrol;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

/** The HTTP both services share: commands mapped onto results, reads, and the ramp endpoints. */
final class HomeControlHttp implements ServiceReads {

    /** The label every request carries. */
    static final String CLIENT_ID = "liminal";

    /** With Jackson 2's defaults, which the services' answers were first read with. */
    static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();

    private static final Logger LOG = LoggerFactory.getLogger(HomeControlHttp.class);
    private static final String PREFER_WAIT = "wait=10";
    private static final Pattern KEY = Pattern.compile("[a-z][a-z0-9_]{0,31}");

    private final RestClient client;

    HomeControlHttp(URI baseUrl, Timeouts timeouts) {
        HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(timeouts.connect())
            .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(timeouts.overall());
        this.client = RestClient.builder()
            .baseUrl(baseUrl.toString())
            .requestFactory(factory)
            .defaultHeader("X-Client-Id", CLIENT_ID)
            .build();
    }

    /** Whether text can be a key of a room or a favourite; anything else is never put in a path. */
    static boolean isKey(String key) {
        return key != null && KEY.matcher(key).matches();
    }

    /**
     * Sends a command and maps the answer.
     *
     * @param kind what is sent
     * @param method the method
     * @param body the JSON body, or null for none
     * @param path the path template
     * @param variables the template's values
     * @return the result; a failure of any kind is a result, never an exception
     */
    CommandResult command(CommandResults.Kind kind, HttpMethod method, ObjectNode body, String path,
            Object... variables) {
        try {
            RestClient.RequestBodySpec request = client.method(method).uri(path, variables);
            if (kind != CommandResults.Kind.RAMP_DELETE) {
                request.header("Prefer", PREFER_WAIT);
            }
            if (body != null) {
                request.contentType(MediaType.APPLICATION_JSON).body(JSON.writeValueAsBytes(body));
            }
            return request.exchange((sent, response) -> CommandResults.of(kind, new CommandResults.Answer(
                response.getStatusCode().value(), response.getHeaders().containsHeader("Preference-Applied"),
                WireReader.body(response.getBody()), response.getHeaders().getFirst("Location"))));
        } catch (RuntimeException e) {
            LOG.debug("A home-control command got no answer: {}", e.getClass().getSimpleName());
            return CommandResults.ofFailure(e);
        }
    }

    private record Fetched(int status, JsonNode body) {
    }

    private Optional<Fetched> fetch(String path, Object... variables) {
        try {
            return Optional.of(client.get().uri(path, variables).exchange((sent, response) ->
                new Fetched(response.getStatusCode().value(), WireReader.body(response.getBody()))));
        } catch (RuntimeException e) {
            LOG.debug("A home-control read got no answer: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** Reads a path and turns a 200's body into a value; anything else, or a body it cannot use, is empty. */
    <T> Optional<T> get(String path, Function<JsonNode, T> reader) {
        return fetch(path).filter(fetched -> fetched.status() == 200).map(fetched -> reader.apply(fetched.body()));
    }

    @Override
    public Optional<ServiceState> state() {
        return get("/v1/state", body -> {
            Map<String, ResourceState> resources = WireReader.resources(body.path("resources"));
            return resources == null ? null : new ServiceState(resources);
        });
    }

    /** The commands lately sent to a resource, the newest first; empty if the listing could not be read. */
    Optional<List<ListedCommand>> commands(String resource) {
        try {
            return client.get()
                .uri(uri -> uri.path("/v1/commands").queryParam("resource", "{resource}").build(resource))
                .exchange((sent, response) -> response.getStatusCode().value() == 200
                    ? Optional.ofNullable(WireReader.listed(WireReader.body(response.getBody())))
                    : Optional.empty());
        } catch (RuntimeException e) {
            LOG.debug("A home-control read got no answer: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    @Override
    public CommandLookup command(String commandId) {
        if (!CommandResults.isCommandId(commandId)) {
            return new CommandLookup.NotFound();
        }
        Optional<Fetched> answer = fetch("/v1/commands/{id}", commandId);
        if (answer.isEmpty()) {
            return new CommandLookup.Unavailable();
        }
        Fetched fetched = answer.get();
        if (fetched.status() == 404) {
            return new CommandLookup.NotFound();
        }
        CommandOutcome outcome = WireReader.outcome(fetched.body());
        return fetched.status() == 200 && outcome.status() != null
            ? new CommandLookup.Found(outcome) : new CommandLookup.Unavailable();
    }
}
