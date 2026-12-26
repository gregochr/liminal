### Changed — Spring Boot 4.2 and Jackson 3

liminal now runs on Spring Boot 4.2.1 (Spring Framework 7, Spring Security 7, Hibernate 7) with Jackson 3, and behaves
as before apart from these: a signed-in CORS preflight is answered 200 with no CORS headers where it was 403; an RFC 7239
`Forwarded` header and an `X-Forwarded-Prefix` header are no longer heeded; server-sent events have a space after `data:`; and `config_rooms.position` and
`config_hue_groups.position` gain a `>= 0` check.
The development database console at `/h2-console` is removed, so no page may now be framed (`X-Frame-Options: DENY`).
