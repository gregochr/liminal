### Changed — dependency sweep

Frontend dev tooling moves to jsdom 31.2.0 and @testing-library/jest-dom 8.0.0 (both majors; no code or test changes
were needed), plus vite 8.4.2, @vitejs/plugin-react 6.3.1, eslint 10.17.0, globals 17.15.0, @testing-library/user-event
14.6.15, @types/react 19.3.3 and eslint-plugin-react-refresh 0.5.8. Backend moves to bcprov-jdk18on 1.87, pitest-maven
1.30.2 and the Maven wrapper's Maven 3.10.3. Dependabot now ignores eclipse-temurin 26 and later, so the Dockerfile stays
on the Java 25 LTS line while patch updates within 25 still arrive.
