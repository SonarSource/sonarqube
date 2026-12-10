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
package org.sonar.server.platform.monitoring;

import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.HealthStatus;
import org.junit.Rule;
import org.junit.Test;
import org.junit.experimental.categories.Category;
import org.sonar.process.systeminfo.protobuf.ProtobufSystemInfo;
import org.sonar.server.es.EsClient;
import org.sonar.server.es.EsTester;
import org.sonar.test.tags.ElasticsearchTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.sonar.process.systeminfo.SystemInfoUtils.attribute;
import static org.sonar.server.platform.monitoring.SystemInfoTesting.assertThatAttributeIs;

@Category(ElasticsearchTest.class)
public class EsStateSectionTest {

  @Rule
  public EsTester es = EsTester.create();

  private EsStateSection underTest = new EsStateSection(es.client());

  @Test
  public void name() {
    assertThat(underTest.toProtobuf().getName()).isEqualTo("Search State");
  }

  @Test
  public void es_state() {
    assertThatAttributeIs(underTest.toProtobuf(), "State", HealthStatus.Green.name().toUpperCase());
  }

  @Test
  public void node_attributes() {
    ProtobufSystemInfo.Section section = underTest.toProtobuf();
    assertThat(attribute(section, "CPU Usage (%)")).isNotNull();
    assertThat(attribute(section, "Disk Available")).isNotNull();
    assertThat(attribute(section, "Store Size")).isNotNull();
    assertThat(attribute(section, "Translog Size")).isNotNull();
  }

  @Test
  public void attributes_displays_exception_message_when_cause_null_when_client_fails() {
    EsClient esClientMock = mock(EsClient.class);
    EsStateSection failingSection = new EsStateSection(esClientMock);
    when(esClientMock.clusterHealthV2(any())).thenThrow(new RuntimeException("RuntimeException with no cause"));

    ProtobufSystemInfo.Section section = failingSection.toProtobuf();
    assertThatAttributeIs(section, "State", "RuntimeException with no cause");
  }

  @Test
  public void attributes_displays_exception_message_when_cause_is_not_ElasticSearchException_when_client_fails() {
    EsClient esClientMock = mock(EsClient.class);
    EsStateSection failingSection = new EsStateSection(esClientMock);
    when(esClientMock.clusterHealthV2(any())).thenThrow(new RuntimeException("RuntimeException with cause not ES", new IllegalArgumentException("some cause message")));

    ProtobufSystemInfo.Section section = failingSection.toProtobuf();
    assertThatAttributeIs(section, "State", "RuntimeException with cause not ES");
  }

  @Test
  public void attributes_displays_cause_message_when_cause_is_ElasticSearchException_when_client_fails() {
    EsClient esClientMock = mock(EsClient.class);
    EsStateSection failingSection = new EsStateSection(esClientMock);
    ElasticsearchException esCause = mock(ElasticsearchException.class);
    when(esCause.getMessage()).thenReturn("some cause message");
    when(esClientMock.clusterHealthV2(any())).thenThrow(new RuntimeException("RuntimeException with ES cause", esCause));

    ProtobufSystemInfo.Section section = failingSection.toProtobuf();
    assertThatAttributeIs(section, "State", "some cause message");
  }
}
