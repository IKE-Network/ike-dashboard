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
/**
 * The IKE Dashboard window and its headless command.
 */
module network.ike.dashboard.app {
    exports network.ike.dashboard.app;

    requires javafx.controls;
    // The standard menus, the macOS app menu and the About box (IKE-Network/ike-desktop).
    requires network.ike.desktop;
    requires java.net.http;
    requires jdk.management;
    requires java.prefs;
    requires java.logging;
    requires java.xml;
    requires network.ike.dashboard.download;
    requires network.ike.dashboard.journal;

    // Test-only (com.sun.net.httpserver.HttpServer standing in for Nexus in *Test classes), as in the
    // download module, whose own requirement already puts it in the application's runtime.
    requires jdk.httpserver;
}
