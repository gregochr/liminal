### Removed — Test Bench and fault injection

The Test Bench screen and the fault-injection tooling behind it (`/api/test-bench/**`, the Sonos and Hue fault switches and
their hooks in the callback controller, the Hue fade step and the event service) are deleted, by the owner's decision. With
no fault injected, behaviour is unchanged. The production-profile test now checks that no `/api/test-bench` endpoint is
mapped.

The deleted switches were heavily tested, which took the mutation score below its threshold, so tests were added for behaviour
that had none or little: startup alarm reconciliation, the Sonos playback service's calls and the settings update and its log.
