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
package org.sonar.db.jira;

import javax.annotation.CheckForNull;
import org.apache.ibatis.annotations.Param;
import org.sonar.db.jira.dto.JiraOrganizationBindingDto;

public interface JiraOrganizationBindingMapper {

  @CheckForNull
  JiraOrganizationBindingDto selectById(@Param("id") String id);

  @CheckForNull
  JiraOrganizationBindingDto selectByIdForUpdate(@Param("id") String id);

  @CheckForNull
  JiraOrganizationBindingDto selectBySonarOrganizationUuid(@Param("sonarOrganizationUuid") String sonarOrganizationUuid);

  void insert(@Param("dto") JiraOrganizationBindingDto dto);

  void update(@Param("dto") JiraOrganizationBindingDto dto);

  int updateIsTokenShared(@Param("id") String id, @Param("isTokenShared") boolean isTokenShared, @Param("updatedAt") long updatedAt);

  int countJiraRelatedDataBySonarOrganizationUuid(@Param("sonarOrganizationUuid") String sonarOrganizationUuid);

  void deleteBySonarOrganizationUuid(@Param("sonarOrganizationUuid") String sonarOrganizationUuid);

  int countAll();
}
