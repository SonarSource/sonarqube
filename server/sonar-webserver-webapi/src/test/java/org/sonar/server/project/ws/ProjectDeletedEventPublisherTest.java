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

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.sonar.api.utils.System2;
import org.sonar.server.project.DeletedProject;
import org.sonar.server.project.Project;
import org.sonarsource.organizations.api.event.ProjectDeletedEvent;
import org.sonarsource.sonarqube.events.api.Event;
import org.sonarsource.sonarqube.events.api.EventAsyncClient;
import org.sonarsource.sonarqube.events.api.EventSource;
import org.sonarsource.sonarqube.events.api.EventSourceBuilder;

import static java.util.Collections.emptyList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProjectDeletedEventPublisherTest {

  private static final long NOW = 1_700_000_000_000L;
  private static final String DEFAULT_ORGANIZATION_UUID = "00000000-0000-4000-0000-000000000000";

  private final EventAsyncClient eventAsyncClient = mock(EventAsyncClient.class);
  private final EventSourceBuilder eventSourceBuilder = mock(EventSourceBuilder.class);
  private final System2 system2 = mock(System2.class);

  private final ProjectDeletedEventPublisher underTest = new ProjectDeletedEventPublisher(eventAsyncClient, eventSourceBuilder, system2);

  @BeforeEach
  void setUp() {
    when(system2.now()).thenReturn(NOW);
    when(eventSourceBuilder.build(ProjectDeletedEventPublisher.SOURCE_DOMAIN, ProjectDeletedEventPublisher.SOURCE_SERVICE))
      .thenReturn(new EventSource(ProjectDeletedEventPublisher.SOURCE_DOMAIN, ProjectDeletedEventPublisher.SOURCE_SERVICE, null, null, null));
    when(eventAsyncClient.publishCrossDomainEvents(any())).thenReturn(CompletableFuture.completedFuture(null));
  }

  @Test
  void onProjectsDeleted_publishesOneEventForASingleProject() {
    underTest.onProjectsDeleted(Set.of(deleted("project-uuid")));

    List<Event<?>> events = publishedEvents();
    assertThat(events).hasSize(1);
    Event<?> event = events.get(0);
    assertThat(event.metadata().eventType()).isEqualTo("Organizations.ProjectDeleted");
    assertThat(event.metadata().eventVersion()).isEqualTo("1.0");
    assertThat(event.metadata().source().domain()).isEqualTo("Core");
    assertThat(event.payload()).isEqualTo(new ProjectDeletedEvent("project-uuid", null, DEFAULT_ORGANIZATION_UUID, NOW));
  }

  @Test
  void onProjectsDeleted_publishesOneEventPerProject() {
    underTest.onProjectsDeleted(Set.of(deleted("uuid-1"), deleted("uuid-2"), deleted("uuid-3")));

    List<Object> payloads = publishedEvents().stream().<Object>map(Event::payload).toList();
    assertThat(payloads)
      .containsExactlyInAnyOrder(
        new ProjectDeletedEvent("uuid-1", null, DEFAULT_ORGANIZATION_UUID, NOW),
        new ProjectDeletedEvent("uuid-2", null, DEFAULT_ORGANIZATION_UUID, NOW),
        new ProjectDeletedEvent("uuid-3", null, DEFAULT_ORGANIZATION_UUID, NOW));
  }

  @Test
  void onProjectsDeleted_publishesNothingWhenNoProject() {
    underTest.onProjectsDeleted(Set.of());

    verify(eventAsyncClient, never()).publishCrossDomainEvents(any());
  }

  @Test
  void onProjectsDeleted_doesNotFailWhenPublishingThrows() {
    when(eventAsyncClient.publishCrossDomainEvents(any())).thenThrow(new IllegalStateException("boom"));

    underTest.onProjectsDeleted(Set.of(deleted("project-uuid")));

    verify(eventAsyncClient).publishCrossDomainEvents(any());
  }

  @Test
  void onProjectsDeleted_doesNotFailWhenPublishingFails() {
    when(eventAsyncClient.publishCrossDomainEvents(any())).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("boom")));

    underTest.onProjectsDeleted(Set.of(deleted("project-uuid")));

    verify(eventAsyncClient).publishCrossDomainEvents(any());
  }

  @Test
  void otherLifeCycleCallbacksDoNotPublish() {
    underTest.onProjectBranchesChanged(Set.of(project("project-uuid")), Set.of("branch-uuid"));
    underTest.onProjectsRekeyed(Set.of());
    underTest.onBranchesDeleted(Set.of("branch-uuid"));

    verifyNoInteractions(eventAsyncClient);
  }

  @SuppressWarnings("unchecked")
  private List<Event<?>> publishedEvents() {
    ArgumentCaptor<Collection<Event<?>>> captor = ArgumentCaptor.forClass(Collection.class);
    verify(eventAsyncClient).publishCrossDomainEvents(captor.capture());
    return List.copyOf(captor.getValue());
  }

  private static DeletedProject deleted(String projectUuid) {
    return new DeletedProject(project(projectUuid), "main-branch-uuid");
  }

  private static Project project(String uuid) {
    return new Project(uuid, "key-" + uuid, "name-" + uuid, null, emptyList());
  }
}
