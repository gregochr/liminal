### Changed — compact object headers

The production JVM now starts with `-XX:+UseCompactObjectHeaders` (JEP 519, a product option in JDK 25), which shrinks every
object's header and so the heap. The unit, integration and PIT runs use the same flag, and CI's Docker job checks the image
carries it.
