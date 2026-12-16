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

import java.util.TreeMap;
import javax.annotation.Nullable;
import org.apache.commons.lang3.StringUtils;
import org.sonar.db.DbClient;
import org.sonar.db.DbSession;
import org.sonar.db.project.ProjectDto;
import org.sonar.server.common.measure.InstanceNclocByLanguage;
import org.sonar.server.user.UserSession;
import org.sonar.server.v2.api.analysis.response.NclocByLanguageRestResponse;

public class NclocByLanguageHandlerImpl implements NclocByLanguageHandler {

  private final DbClient dbClient;
  private final UserSession userSession;
  private final InstanceNclocByLanguage instanceNclocByLanguage;

  public NclocByLanguageHandlerImpl(DbClient dbClient, UserSession userSession, InstanceNclocByLanguage instanceNclocByLanguage) {
    this.dbClient = dbClient;
    this.userSession = userSession;
    this.instanceNclocByLanguage = instanceNclocByLanguage;
  }

  @Override
  public NclocByLanguageRestResponse getNclocByLanguage(@Nullable String projectKey) {
    checkPermission(projectKey);
    InstanceNclocByLanguage.Snapshot snapshot = instanceNclocByLanguage.get();
    return new NclocByLanguageRestResponse(new TreeMap<>(snapshot.nclocByLanguage()), snapshot.computedAt());
  }

  private void checkPermission(@Nullable String projectKey) {
    if (StringUtils.isBlank(projectKey)) {
      userSession.checkIsSystemAdministrator();
      return;
    }
    try (DbSession dbSession = dbClient.openSession(false)) {
      ProjectDto project = dbClient.projectDao().selectProjectByKey(dbSession, projectKey).orElse(null);
      ScanPermission.checkScanPermission(userSession, project);
    }
  }
}
