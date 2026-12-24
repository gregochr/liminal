package org.gregochr.liminal.service.live;

import org.gregochr.liminal.homecontrol.HomeControlListener;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.service.ServiceName;
import org.gregochr.liminal.service.settings.CatalogueService;

import java.util.Map;

/**
 * Has a service's catalogue read again on every snapshot and when the service says it changed. The reading is on
 * another thread, so the follower is not held up.
 */
public class FollowerListener implements HomeControlListener {

    private final ServiceName service;
    private final CatalogueService catalogues;

    /** Makes it for one service. */
    public FollowerListener(ServiceName service, CatalogueService catalogues) {
        this.service = service;
        this.catalogues = catalogues;
    }

    @Override
    public void onSnapshot(Map<String, ResourceState> resources) {
        catalogues.changed(service);
    }

    @Override
    public void onCatalogueChanged() {
        catalogues.changed(service);
    }
}
