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
package org.sonar.db.qualitygate;

import java.time.Instant;

/**
 * @since 9.2
 */
public class QualityGateGroupPermissionsDto {

  private String uuid;
  private String groupUuid;
  private String qualityGateUuid;
  private Instant createdAt;

  public QualityGateGroupPermissionsDto() {
  }

  public String getUuid() {
    return uuid;
  }

  public QualityGateGroupPermissionsDto setUuid(String uuid) {
    this.uuid = uuid;
    return this;
  }

  public String getGroupUuid() {
    return groupUuid;
  }

  public QualityGateGroupPermissionsDto setGroupUuid(String groupUuid) {
    this.groupUuid = groupUuid;
    return this;
  }

  public String getQualityGateUuid() {
    return qualityGateUuid;
  }

  public QualityGateGroupPermissionsDto setQualityGateUuid(String qualityGateUuid) {
    this.qualityGateUuid = qualityGateUuid;
    return this;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public QualityGateGroupPermissionsDto setCreatedAt(Instant createdAt) {
    this.createdAt = createdAt;
    return this;
  }

}
