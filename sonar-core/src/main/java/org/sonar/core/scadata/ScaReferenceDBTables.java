/*
 * SonarQube
 * Copyright (C) SonarSource Sàrl
 * mailto:info AT sonarsource DOT com
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301, USA.
 */
package org.sonar.core.scadata;

public final class ScaReferenceDBTables {

  public static final String EPSS_SCORES = "sca_ref_epss_scores";
  public static final String KEV_VULNERABILITIES = "sca_ref_kev_vulns";
  public static final String LICENSING_INFOS = "sca_ref_licensing_infos";
  public static final String OSV_AFFECTED_RANGES = "sca_ref_osv_aff_ranges";
  public static final String OSV_AFFECTED_VERSIONS = "sca_ref_osv_aff_versions";
  public static final String OSV_VULNERABILITIES = "sca_ref_osv_vulns";
  public static final String REACHABILITY_DEFINITIONS = "sca_ref_reachability_defs";
  public static final String UPSTREAM_PACKAGES = "sca_ref_upstream_pkgs";
  public static final String UPSTREAM_RELEASES = "sca_ref_upstream_releases";

  private ScaReferenceDBTables() {
    // prevents instantiation
  }
}
