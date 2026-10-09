package org.gregochr.sonos;

import org.gregochr.sonos.model.SonosClientConfig;
import org.gregochr.sonos.model.SonosCredentials;
import org.springframework.web.client.RestTemplate;

import java.util.List;

/**
 * A {@link LiminalSonosClient} whose group lookup is fixed, for tests of the status reads.
 *
 * <p>The library's own {@code resolveGroupIds} cannot run under this project's Spring
 * Framework 7 — it builds an {@code HttpEntity} from an {@code HttpHeaders} treated as a
 * {@code MultiValueMap}, which dies with an {@code IncompatibleClassChangeError} (see
 * {@link SeededSonosToken}). That is a separate defect from the one these tests cover, so they
 * stub the group lookup and exercise everything after it. Delete when the library is fixed.
 */
public class StubbedGroupSonosClient extends LiminalSonosClient {

    private final List<String> groupIds;

    public StubbedGroupSonosClient(SonosClientConfig config, RestTemplate restTemplate, List<String> groupIds) {
        super(config, restTemplate);
        this.groupIds = groupIds;
    }

    @Override
    List<String> resolveGroupIds(List<String> deviceIds, SonosCredentials credentials) {
        return groupIds;
    }
}
