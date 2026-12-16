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
package org.sonar.server.v2.api.analysis.service;

import javax.annotation.Nullable;
import org.sonar.db.permission.GlobalPermission;
import org.sonar.db.permission.ProjectPermission;
import org.sonar.db.project.ProjectDto;
import org.sonar.server.user.UserSession;

import static org.sonar.server.user.AbstractUserSession.insufficientPrivilegesException;

/**
 * The permission to analyze a project, as required by the endpoints used by the scanner engine.
 */
final class ScanPermission {

  private ScanPermission() {
    // only static methods
  }

  /**
   * Checks that the user can analyze the project: with the global scan permission or the scan permission on the project, or,
   * when the project doesn't exist yet, with the permission to provision projects, as {@code ReportSubmitter} requires it to
   * create the project on its first analysis.
   *
   * @param project the project, or null when it doesn't exist yet
   * @throws org.sonar.server.exceptions.ForbiddenException if the user can't analyze the project
   */
  static void checkScanPermission(UserSession userSession, @Nullable ProjectDto project) {
    boolean allowed = userSession.hasPermission(GlobalPermission.SCAN) || (project == null
      ? userSession.hasPermission(GlobalPermission.PROVISION_PROJECTS)
      : userSession.hasEntityPermission(ProjectPermission.SCAN, project));
    if (!allowed) {
      throw insufficientPrivilegesException();
    }
  }
}
