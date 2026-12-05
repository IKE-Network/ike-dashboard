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

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where a running Komet writes its logs (KEC, 2026-12-04: "You should be able to identify where komet is
 * writing its logs?"; IKE-Network/ike-issues#1438). The place is read from the Komet's own configuration,
 * and no default is assumed: Komet's command line names its log configuration,
 * {@code -Dlog4j.configurationFile=}, and that file gives the folder its log files are written in.
 *
 * <p>A Komet has two kinds of output. Its <em>logs</em> are the files this class finds, which Komet names
 * by the time it started and removes after a set number of days. Its <em>console output</em> is its
 * standard output, which is a file in the dashboard's log folder for a Komet that the dashboard started.
 *
 * <p>Plain Java, with no JavaFX.
 */
final class KometLogs {

    /** The option on Komet's command line that names its log configuration. */
    static final String CONFIGURATION_OPTION = "-Dlog4j.configurationFile=";

    /** A placeholder of the configuration: {@code ${name}}, {@code ${sys:name}}, or another kind. */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^${}]+)}");

    private KometLogs() {
    }

    /**
     * The folder a running Komet writes its logs in.
     *
     * @param program   the Komet's program, its {@code java}
     * @param arguments the Komet's arguments, as its command line has them
     * @param userHome  the home folder of the person the Komet runs as
     * @return the folder, or empty when the dashboard cannot read it: the Komet names no configuration and
     *         has none beside its runtime, or the configuration takes the folder from something the
     *         dashboard cannot see
     */
    static Optional<Path> folder(Optional<Path> program, List<String> arguments, Path userHome) {
        return folder(program, arguments, name -> name.equals("user.home") ? Optional.of(userHome.toString()) : Optional.empty());
    }

    /**
     * The folder a running Komet writes its logs in, with what is known of the Komet's own system
     * properties. A property that Komet's command line sets is taken from there first.
     *
     * @param program        the Komet's program, its {@code java}
     * @param arguments      the Komet's arguments, as its command line has them
     * @param systemProperty the value of a system property of the Komet that its command line does not set,
     *                       when the dashboard knows it
     * @return the folder, or empty when the dashboard cannot read it
     */
    static Optional<Path> folder(Optional<Path> program, List<String> arguments, Function<String, Optional<String>> systemProperty) {
        Optional<Path> configuration = arguments.stream().filter(argument -> argument.startsWith(CONFIGURATION_OPTION))
                .map(argument -> argument.substring(CONFIGURATION_OPTION.length())).findFirst().flatMap(KometLogs::file)
                // A Komet whose command line names none reads the one beside its runtime: conf/log4j2.xml.
                .or(() -> program.map(java -> java.resolveSibling("..").resolve("conf").resolve("log4j2.xml").normalize()))
                .filter(Files::isRegularFile);
        Map<String, String> system = new LinkedHashMap<>();
        for (String argument : arguments) {
            if (argument.startsWith("-D") && argument.contains("=")) {
                system.put(argument.substring(2, argument.indexOf('=')), argument.substring(argument.indexOf('=') + 1));
            }
        }
        return configuration.flatMap(file -> folder(file,
                name -> Optional.ofNullable(system.get(name)).or(() -> systemProperty.apply(name))));
    }

    /**
     * The folder a log configuration has its log files written in: the folder of the first file it names.
     *
     * @param configuration  the configuration, a Log4j XML file
     * @param systemProperty the value of a system property of the Komet, when the dashboard knows it
     * @return the folder, or empty when the file names none or names it by something the dashboard cannot see
     */
    static Optional<Path> folder(Path configuration, Function<String, Optional<String>> systemProperty) {
        Document document;
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            document = factory.newDocumentBuilder().parse(configuration.toFile());
        } catch (Exception e) {
            return Optional.empty();
        }
        Map<String, String> properties = new LinkedHashMap<>();
        NodeList named = document.getElementsByTagName("Property");
        for (int index = 0; index < named.getLength(); index++) {
            Element property = (Element) named.item(index);
            if (property.hasAttribute("name")) {
                properties.put(property.getAttribute("name"), property.hasAttribute("value")
                        ? property.getAttribute("value") : property.getTextContent().strip());
            }
        }
        NodeList all = document.getElementsByTagName("*");
        for (int index = 0; index < all.getLength(); index++) {
            Element element = (Element) all.item(index);
            for (String attribute : List.of("fileName", "filePattern")) {
                if (element.hasAttribute(attribute)) {
                    Optional<Path> folder = resolved(element.getAttribute(attribute), properties, systemProperty)
                            .flatMap(KometLogs::folderOf);
                    if (folder.isPresent()) {
                        return folder;
                    }
                }
            }
        }
        return Optional.empty();
    }

    /** A value with its placeholders filled in, or empty when one of them is not the dashboard's to know. */
    private static Optional<String> resolved(String value, Map<String, String> properties,
                                             Function<String, Optional<String>> systemProperty) {
        String text = value;
        // A property may name another; a file of this kind nests them a few deep at most.
        for (int depth = 0; depth < 8; depth++) {
            Matcher placeholder = PLACEHOLDER.matcher(text);
            if (!placeholder.find()) {
                return Optional.of(text);
            }
            String name = placeholder.group(1);
            Optional<String> replacement = name.startsWith("sys:") ? systemProperty.apply(name.substring(4))
                    : name.contains(":") ? Optional.empty() : Optional.ofNullable(properties.get(name));
            if (replacement.isEmpty()) {
                return Optional.empty();
            }
            text = text.substring(0, placeholder.start()) + replacement.get() + text.substring(placeholder.end());
        }
        return Optional.empty();
    }

    /** The folder of a file's name or pattern: what comes before the last separator, when that is a whole path. */
    private static Optional<Path> folderOf(String file) {
        int separator = Math.max(file.lastIndexOf('/'), file.lastIndexOf('\\'));
        if (separator <= 0) {
            return Optional.empty();
        }
        String folder = file.substring(0, separator);
        // A date or a counter belongs in the file's name; a folder made of one is not one the dashboard can name.
        if (folder.contains("%") || folder.contains("$")) {
            return Optional.empty();
        }
        try {
            Path path = Path.of(folder);
            return path.isAbsolute() ? Optional.of(path.normalize()) : Optional.empty();
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }

    /** The file a command line names its configuration by: a path, or a {@code file:} address. */
    private static Optional<Path> file(String named) {
        try {
            String first = named.split(",")[0].strip();
            return Optional.of(first.startsWith("file:") ? Path.of(URI.create(first)) : Path.of(first));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }
}
