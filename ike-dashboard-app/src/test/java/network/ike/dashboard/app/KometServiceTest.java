/*
 * Copyright © 2026 IKE Network (support@ike.network)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package network.ike.dashboard.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KometServiceTest {

    @TempDir
    Path folder;

    @Test
    void anAddressAndAPortAsTypedNameAService() {
        assertThat(KometService.of(" localhost ", " 9095 ")).contains(new KometService("localhost", 9095));
        assertThat(KometService.of("10.0.0.5", "9096")).contains(new KometService("10.0.0.5", 9096));
        assertThat(KometService.problem("svc.example.com", "443")).isEmpty();
    }

    @Test
    void whatNamesNoServiceIsSaidAndNotOpened() {
        assertThat(KometService.problem("", "9095")).hasValueSatisfying(text -> assertThat(text).contains("address"));
        assertThat(KometService.problem("localhost", "")).hasValueSatisfying(text -> assertThat(text).contains("9095"));
        assertThat(KometService.problem("localhost", "port")).contains("port is not a port number.");
        assertThat(KometService.problem("localhost", "70000")).hasValueSatisfying(text -> assertThat(text).contains("1 to 65535"));
        assertThat(KometService.problem("localhost", "0")).hasValueSatisfying(text -> assertThat(text).contains("1 to 65535"));
        assertThat(KometService.problem("http://host", "9095")).hasValueSatisfying(text -> assertThat(text).contains("alone"));
        assertThat(KometService.problem("two words", "9095")).hasValueSatisfying(text -> assertThat(text).contains("alone"));
        assertThat(KometService.problem("[::1]", "9095")).hasValueSatisfying(text -> assertThat(text).contains("brackets"));
        assertThat(KometService.of("", "9095")).isEmpty();
        assertThatThrownBy(() -> new KometService("localhost", -1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void kometsArgumentAndOptionsNameTheService() {
        KometService service = new KometService("10.0.0.5", 9096);

        assertThat(service.text()).isEqualTo("10.0.0.5:9096");
        assertThat(service.argument()).isEqualTo("--grpc=10.0.0.5:9096");
        assertThat(service.javaOptions()).isEqualTo("-Dkomet.grpc.host=10.0.0.5 -Dkomet.grpc.port=9096");
        assertThat(new KometService("::1", 9095).argument()).as("an IPv6 address goes in brackets for --grpc")
                .isEqualTo("--grpc=[::1]:9095");
    }

    @Test
    void aKometFromTheChangeOnTakesTheArgument() {
        assertThat(KometService.takesArgument(komet("26.1218.1517", Path.of("/nowhere/Komet")))).isTrue();
        assertThat(KometService.takesArgument(komet("26.1219.100", Path.of("/nowhere/Komet")))).isTrue();
        assertThat(KometService.takesArgument(komet("26.1218.1516", Path.of("/nowhere/Komet")))).isFalse();
        assertThat(KometService.takesArgument(komet("26.1122.2027", Path.of("/nowhere/Komet")))).isFalse();
    }

    @Test
    void theLaunchPassesTheArgumentAndWhereKometTakesOptionsTheProperties() throws Exception {
        KometService service = new KometService("localhost", 9095);
        Path launcher = folder.resolve("bin/launchKomet");
        Files.createDirectories(launcher.getParent());
        Files.writeString(launcher, "#!/bin/sh\nexec java $KOMET_JAVA_OPTS -m komet\n");
        KometInstallation takesOptions = komet("26.1218.1600", launcher);
        KometInstallation bundle = komet("26.1218.1600", folder.resolve("Komet.app/Contents/MacOS/Komet"));
        OpenAs nobody = OpenAs.of(Authors.current(folder.resolve("home"), Map.of()), OpenAs.Assistant.NAMED);

        assertThat(KometLauncher.command(takesOptions, service)).containsExactly(launcher.toString(), "--grpc=localhost:9095");
        assertThat(KometLauncher.serviceEnvironment(takesOptions, service, nobody))
                .containsEntry(HeapSizing.JAVA_OPTS_VARIABLE, "-Dkomet.grpc.host=localhost -Dkomet.grpc.port=9095")
                .doesNotContainKey(HeapSizing.MAX_HEAP_VARIABLE);
        assertThat(KometLauncher.serviceEnvironment(bundle, service, nobody))
                .as("an application bundle takes no options; its picker's field is typed")
                .doesNotContainKey(HeapSizing.JAVA_OPTS_VARIABLE);
    }

    private static KometInstallation komet(String version, Path executable) {
        return new KometInstallation("Komet Desktop " + version, version, executable.getParent(), executable);
    }
}
