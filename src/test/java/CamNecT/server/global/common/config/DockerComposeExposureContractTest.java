package CamNecT.server.global.common.config;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class DockerComposeExposureContractTest {

    @Test
    void productionAppIsPublishedOnlyOnLoopback() throws Exception {
        String compose = Files.readString(Path.of("docker-compose.prod.yml"));
        var yaml = new org.yaml.snakeyaml.Yaml();
        java.util.Map<?, ?> config = yaml.load(compose);
        var services = (java.util.Map<?, ?>) config.get("services");
        var app = (java.util.Map<?, ?>) services.get("app");
        assertThat(((java.util.Map<?, ?>) app.get("deploy")).get("replicas")).isEqualTo(1);
        assertThat(app.get("container_name")).isEqualTo("camnect-server");
        assertThat(compose.lines().map(String::trim).filter(line -> line.contains(":8080")).toList())
                .containsExactly("- \"127.0.0.1:8080:8080\"");
    }
}
