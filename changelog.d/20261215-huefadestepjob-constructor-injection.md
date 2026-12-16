### Changed — HueFadeStepJob takes its collaborators through its constructor; no field injection anywhere

`HueFadeStepJob`'s three `@Autowired` setter fields become constructor arguments (the chaos switches stay optional,
since they are not deployed in production), and the bridge client is created through a new `HueBridgeClientFactory` bean
so a test can replace the device. `HueFadeStepJobFiringIT` fires a fade step through the real Quartz scheduler and
Spring context and proves it reaches the Hue client. ArchUnit now forbids field injection across all of `src/main`, with
no exclusions.
