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
 * @since 4.3
 */
public class QualityGateDto {

  private String name;
  private String uuid;
  private boolean isBuiltIn;
  private boolean aiCodeSupported;
  private Instant createdAt;
  private Instant updatedAt;

  public QualityGateDto() {
    // Default constructor required by MyBatis
  }

  public String getUuid() {
    return uuid;
  }

  public QualityGateDto setUuid(String uuid) {
    this.uuid = uuid;
    return this;
  }

  public String getName() {
    return name;
  }

  public QualityGateDto setName(String name) {
    this.name = name;
    return this;
  }

  public boolean isBuiltIn() {
    return isBuiltIn;
  }

  public QualityGateDto setBuiltIn(boolean builtIn) {
    isBuiltIn = builtIn;
    return this;
  }

  public boolean isAiCodeSupported() {
    return aiCodeSupported;
  }

  public QualityGateDto setAiCodeSupported(boolean aiCodeSupported) {
    this.aiCodeSupported = aiCodeSupported;
    return this;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public QualityGateDto setCreatedAt(Instant createdAt) {
    this.createdAt = createdAt;
    return this;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }

  public QualityGateDto setUpdatedAt(Instant updatedAt) {
    this.updatedAt = updatedAt;
    return this;
  }
}
