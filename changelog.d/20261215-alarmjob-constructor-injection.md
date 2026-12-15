### Changed — AlarmJob takes its collaborators through its constructor

`AlarmJob` no longer has eight `@Autowired` setter-injected fields: its collaborators are final fields set by the
constructor, which Spring Boot's Quartz job factory resolves for every firing. A new integration test fires a job
through the real Quartz scheduler and Spring context and proves it plays the alarm, and the unused "no
NotificationService wired" branch is gone because the field can no longer be null.
