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
package org.sonar.db.permission.template;

import java.time.Instant;
import javax.annotation.CheckForNull;
import javax.annotation.Nullable;

public class PermissionTemplateDto {
  private String name;
  private String uuid;
  private String description;
  private String keyPattern;
  private Instant createdAt;
  private Instant updatedAt;

  public PermissionTemplateDto() {
    // Default constructor required by MyBatis
  }

  public String getName() {
    return name;
  }

  public PermissionTemplateDto setName(String name) {
    this.name = name;
    return this;
  }

  /**
   * @since 5.2 the kee column is a proper uuid. Before that it was build on the name + timestamp
   */
  public String getUuid() {
    return uuid;
  }

  /**
   * @since 5.2 the kee column is a proper uuid. Before it was build on the name + timestamp
   */
  public PermissionTemplateDto setUuid(String uuid) {
    this.uuid = uuid;
    return this;
  }

  @CheckForNull
  public String getDescription() {
    return description;
  }

  public PermissionTemplateDto setDescription(@Nullable String description) {
    this.description = description;
    return this;
  }

  @CheckForNull
  public String getKeyPattern() {
    return keyPattern;
  }

  public PermissionTemplateDto setKeyPattern(@Nullable String regexp) {
    this.keyPattern = regexp;
    return this;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public PermissionTemplateDto setCreatedAt(Instant createdAt) {
    this.createdAt = createdAt;
    return this;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }

  public PermissionTemplateDto setUpdatedAt(Instant updatedAt) {
    this.updatedAt = updatedAt;
    return this;
  }
}
