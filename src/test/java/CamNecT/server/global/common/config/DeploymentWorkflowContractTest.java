package CamNecT.server.global.common.config;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DeploymentWorkflowContractTest {

    @Test
    void releaseRequiresTestsAndMemoryCheckOfTheBuiltImage() throws Exception {
        try (var reader = Files.newBufferedReader(Path.of(".github/workflows/deploy.yml"))) {
            Map<String, Map<String, Map<String, Object>>> workflow = new Yaml().load(reader);
            var jobs = workflow.get("jobs");

            assertThat(jobs.get("test")).doesNotContainKey("needs");
            assertThat(jobs.get("test").get("uses")).isEqualTo("./.github/workflows/ci.yml");
            assertThat(Files.readString(Path.of(".github/workflows/ci.yml")))
                    .contains("workflow_call:", "mysql:8.0.45", "PHONE_MYSQL_MIGRATION_URL", "./gradlew test");
            assertThat(jobs.get("build")).doesNotContainKey("needs");
            assertThat(jobs.get("build").get("steps").toString())
                    .contains("docker/build-push-action").doesNotContain("appleboy/ssh-action", ":latest");
            var memoryCheck = jobs.get("verify-memory");
            assertThat(memoryCheck.get("needs")).isEqualTo("build");
            assertThat(memoryCheck.get("uses")).isEqualTo("./.github/workflows/release-memory-arm.yml");
            assertThat(memoryCheck.get("with")).isEqualTo(Map.of(
                    "release_sha", "${{ github.sha }}",
                    "digest", "${{ needs.build.outputs.digest }}"));
            assertThat(jobs.get("release").get("needs"))
                    .isEqualTo(java.util.List.of("test", "build", "verify-memory"));
            assertThat(jobs.get("release").get("steps").toString())
                    .contains("imagetools create", "appleboy/scp-action", "appleboy/ssh-action");
        }
    }
}
