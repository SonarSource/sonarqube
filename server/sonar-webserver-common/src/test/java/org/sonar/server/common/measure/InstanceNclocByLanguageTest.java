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
package org.sonar.server.common.measure;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.slf4j.event.Level;
import org.sonar.api.impl.utils.TestSystem2;
import org.sonar.api.testfixtures.log.LogTesterJUnit5;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InstanceNclocByLanguageTest {

  private static final long NOW = 1_700_000_000_000L;

  @RegisterExtension
  private final LogTesterJUnit5 logTester = new LogTesterJUnit5();

  private final NclocByLanguageCalculator calculator = mock(NclocByLanguageCalculator.class);
  private final TestSystem2 system2 = new TestSystem2().setNow(NOW);
  private final InstanceNclocByLanguage underTest = new InstanceNclocByLanguage(calculator, system2);

  @Test
  void get_shouldReturnTheComputedNcloc_withTheComputationTime() {
    when(calculator.compute()).thenReturn(Map.of("abl", 1200L));

    InstanceNclocByLanguage.Snapshot snapshot = underTest.get();

    assertThat(snapshot.nclocByLanguage()).containsOnly(Map.entry("abl", 1200L));
    assertThat(snapshot.computedAt()).isEqualTo(Instant.ofEpochMilli(NOW));
  }

  @Test
  void get_shouldReuseTheComputedNcloc_forTwentyFourHours() {
    when(calculator.compute()).thenReturn(Map.of("abl", 1200L), Map.of("abl", 1500L));

    underTest.get();
    advance(InstanceNclocByLanguage.RETENTION.minusMinutes(1));

    assertThat(underTest.get().nclocByLanguage()).containsEntry("abl", 1200L);
    verify(calculator, times(1)).compute();
  }

  @Test
  void get_shouldComputeAgain_afterTwentyFourHours() {
    when(calculator.compute()).thenReturn(Map.of("abl", 1200L), Map.of("abl", 1500L));

    underTest.get();
    advance(InstanceNclocByLanguage.RETENTION);

    InstanceNclocByLanguage.Snapshot recomputed = underTest.get();
    assertThat(recomputed.nclocByLanguage()).containsEntry("abl", 1500L);
    assertThat(recomputed.computedAt()).isEqualTo(Instant.ofEpochMilli(NOW).plus(InstanceNclocByLanguage.RETENTION));
    verify(calculator, times(2)).compute();
  }

  @Test
  void get_shouldNotKeepAFailedComputation() {
    when(calculator.compute()).thenThrow(new IllegalStateException("Database unavailable")).thenReturn(Map.of("abl", 1200L));

    assertThatThrownBy(underTest::get).hasMessage("Database unavailable");
    assertThat(underTest.get().nclocByLanguage()).containsEntry("abl", 1200L);
  }

  @Test
  void get_shouldComputeOnlyOnce_whenCalledConcurrently() throws Exception {
    CountDownLatch computationStarted = new CountDownLatch(1);
    CountDownLatch finishComputation = new CountDownLatch(1);
    AtomicInteger computations = new AtomicInteger();
    when(calculator.compute()).thenAnswer(invocation -> {
      computations.incrementAndGet();
      computationStarted.countDown();
      finishComputation.await(10, TimeUnit.SECONDS);
      return Map.of("abl", 1200L);
    });
    AtomicReference<InstanceNclocByLanguage.Snapshot> firstResult = new AtomicReference<>();
    AtomicReference<InstanceNclocByLanguage.Snapshot> secondResult = new AtomicReference<>();
    Thread first = new Thread(() -> firstResult.set(underTest.get()));
    Thread second = new Thread(() -> secondResult.set(underTest.get()));

    first.start();
    assertThat(computationStarted.await(10, TimeUnit.SECONDS)).isTrue();
    second.start();
    await("the second thread waits for the computation of the first one").atMost(10, TimeUnit.SECONDS)
      .until(() -> second.getState() == Thread.State.TIMED_WAITING);
    finishComputation.countDown();
    first.join(10_000);
    second.join(10_000);

    assertThat(firstResult.get()).isNotNull().isSameAs(secondResult.get());
    assertThat(computations).hasValue(1);
  }

  @Test
  void get_shouldFail_whenInterruptedWhileWaitingForTheComputationOfAnotherThread() throws Exception {
    CountDownLatch computationStarted = new CountDownLatch(1);
    CountDownLatch finishComputation = new CountDownLatch(1);
    when(calculator.compute()).thenAnswer(invocation -> {
      computationStarted.countDown();
      finishComputation.await(10, TimeUnit.SECONDS);
      return Map.of("abl", 1200L);
    });
    AtomicReference<Throwable> secondFailure = new AtomicReference<>();
    AtomicBoolean secondInterrupted = new AtomicBoolean();
    Thread first = new Thread(underTest::get);
    Thread second = new Thread(() -> {
      try {
        underTest.get();
      } catch (RuntimeException e) {
        secondFailure.set(e);
        secondInterrupted.set(Thread.currentThread().isInterrupted());
      }
    });

    first.start();
    assertThat(computationStarted.await(10, TimeUnit.SECONDS)).isTrue();
    second.start();
    await("the second thread waits for the computation of the first one").atMost(10, TimeUnit.SECONDS)
      .until(() -> second.getState() == Thread.State.TIMED_WAITING);
    second.interrupt();
    second.join(10_000);
    finishComputation.countDown();
    first.join(10_000);

    assertThat(secondFailure.get()).isInstanceOf(IllegalStateException.class)
      .hasMessage("Interrupted while waiting for the ncloc by language of the instance");
    assertThat(secondInterrupted).isTrue();
    verify(calculator, times(1)).compute();
  }

  @Test
  void get_shouldWarn_whenTheComputationFails() {
    when(calculator.compute()).thenAnswer(invocation -> {
      advance(Duration.ofMillis(1500));
      throw new IllegalStateException("Database unavailable");
    });

    assertThatThrownBy(underTest::get).hasMessage("Database unavailable");

    assertThat(logTester.logs(Level.WARN)).containsExactly("Computing the ncloc by language of the instance failed after 1500 ms");
  }

  @Test
  void get_shouldLogTheDurationOfTheComputation() {
    when(calculator.compute()).thenAnswer(invocation -> {
      advance(Duration.ofMillis(1500));
      return Map.of("abl", 1200L);
    });

    InstanceNclocByLanguage.Snapshot snapshot = underTest.get();

    assertThat(logTester.logs(Level.INFO)).containsExactly("Computed the ncloc by language of the instance in 1500 ms");
    assertThat(logTester.logs(Level.WARN)).isEmpty();
    assertThat(snapshot.computedAt()).isEqualTo(Instant.ofEpochMilli(NOW + 1500));
  }

  @Test
  void get_shouldWarn_whenTheComputationIsSlow() {
    when(calculator.compute()).thenAnswer(invocation -> {
      advance(InstanceNclocByLanguage.SLOW_COMPUTATION);
      return Map.of("abl", 1200L);
    });

    underTest.get();

    assertThat(logTester.logs(Level.WARN)).containsExactly(
      "Computing the ncloc by language of the instance took 30000 ms. The scanner engine waits for it, with a default read timeout of 60 s");
    assertThat(logTester.logs(Level.INFO)).isEmpty();
  }

  private void advance(Duration duration) {
    system2.setNow(system2.now() + duration.toMillis());
  }
}
