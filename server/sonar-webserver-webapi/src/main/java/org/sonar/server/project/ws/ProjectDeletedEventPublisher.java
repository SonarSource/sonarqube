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
package org.sonar.server.project.ws;

import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonar.api.server.ServerSide;
import org.sonar.api.utils.System2;
import org.sonar.server.project.DeletedProject;
import org.sonar.server.project.Project;
import org.sonar.server.project.ProjectLifeCycleListener;
import org.sonar.server.project.RekeyedProject;
import org.sonarsource.organizations.api.event.ProjectDeletedEvent;
import org.sonarsource.organizations.server.DefaultOrganizationProvider;
import org.sonarsource.sonarqube.events.api.BaseEvent;
import org.sonarsource.sonarqube.events.api.Event;
import org.sonarsource.sonarqube.events.api.EventAsyncClient;
import org.sonarsource.sonarqube.events.api.EventMetadata;
import org.sonarsource.sonarqube.events.api.EventSource;
import org.sonarsource.sonarqube.events.api.EventSourceBuilder;

@ServerSide
public class ProjectDeletedEventPublisher implements ProjectLifeCycleListener {

  private static final Logger LOG = LoggerFactory.getLogger(ProjectDeletedEventPublisher.class);

  static final String SOURCE_DOMAIN = "Core";
  static final String SOURCE_SERVICE = "ProjectDeletedEventPublisher";

  private final EventAsyncClient eventAsyncClient;
  private final EventSourceBuilder eventSourceBuilder;
  private final System2 system2;

  public ProjectDeletedEventPublisher(EventAsyncClient eventAsyncClient, EventSourceBuilder eventSourceBuilder, System2 system2) {
    this.eventAsyncClient = eventAsyncClient;
    this.eventSourceBuilder = eventSourceBuilder;
    this.system2 = system2;
  }

  @Override
  public void onProjectsDeleted(Set<DeletedProject> projects) {
    if (projects.isEmpty()) {
      return;
    }
    try {
      EventSource source = eventSourceBuilder.build(SOURCE_DOMAIN, SOURCE_SERVICE);
      long deletionDate = system2.now();
      List<Event<?>> events = projects.stream()
        .map(DeletedProject::project)
        .<Event<?>>map(project -> toEvent(source, project, deletionDate))
        .toList();
      eventAsyncClient.publishCrossDomainEvents(events).whenComplete((result, failure) -> {
        if (failure != null) {
          LOG.warn("Failed to publish {} event(s) of type {}", events.size(), ProjectDeletedEvent.EVENT_TYPE, failure);
        }
      });
    } catch (RuntimeException e) {
      // Publishing must never break the deletion of a project.
      LOG.warn("Failed to publish {} events for {} deleted project(s)", ProjectDeletedEvent.EVENT_TYPE, projects.size(), e);
    }
  }

  private static BaseEvent<ProjectDeletedEvent> toEvent(EventSource source, Project project, long deletionDate) {
    return new BaseEvent<>(
      new EventMetadata(source, ProjectDeletedEvent.EVENT_TYPE, ProjectDeletedEvent.EVENT_VERSION),
      new ProjectDeletedEvent(project.getUuid(), null, DefaultOrganizationProvider.ID.toString(), deletionDate));
  }

  @Override
  public void onProjectBranchesChanged(Set<Project> projects, Set<String> impactedBranches) {
    // nothing to do
  }

  @Override
  public void onProjectsRekeyed(Set<RekeyedProject> rekeyedProjects) {
    // nothing to do
  }
}
