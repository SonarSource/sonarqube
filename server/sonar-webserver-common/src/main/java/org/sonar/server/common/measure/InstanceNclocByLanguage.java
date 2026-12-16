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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import javax.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonar.api.server.ServerSide;
import org.sonar.api.utils.System2;
import org.sonar.server.exceptions.ServerException;

import static java.net.HttpURLConnection.HTTP_UNAVAILABLE;

/**
 * The ncloc of each language in the instance, computed by {@link NclocByLanguageCalculator} and kept in memory for 24 hours,
 * as the computation reads the measures of all the branches of all the projects. Only one computation runs at a time: the
 * other callers wait for its result, for at most {@link #MAX_WAIT}, then fail with a 503. A failed computation is not kept, so
 * the next caller computes again. The duration of each computation is logged, as a warning when it gets close to the read
 * timeout of the scanner engine, which waits for it, or when it fails.
 * <p>
 * The wait is bounded because the callers hold a thread of the web server, which serves all the other requests: the
 * computation goes on, so a later caller gets its result.
 * </p>
 */
@ServerSide
public class InstanceNclocByLanguage {

  static final Duration RETENTION = Duration.ofHours(24);
  static final Duration SLOW_COMPUTATION = Duration.ofSeconds(30);
  static final Duration MAX_WAIT = Duration.ofSeconds(30);

  private static final Logger LOG = LoggerFactory.getLogger(InstanceNclocByLanguage.class);

  private final NclocByLanguageCalculator calculator;
  private final System2 system2;
  private final AtomicReference<Snapshot> snapshot = new AtomicReference<>();
  private final ReentrantLock lock = new ReentrantLock();

  public InstanceNclocByLanguage(NclocByLanguageCalculator calculator, System2 system2) {
    this.calculator = calculator;
    this.system2 = system2;
  }

  public Snapshot get() {
    Snapshot current = snapshot.get();
    if (isFresh(current)) {
      return current;
    }
    lock();
    try {
      current = snapshot.get();
      if (isFresh(current)) {
        return current;
      }
      Snapshot computed = compute();
      snapshot.set(computed);
      return computed;
    } finally {
      lock.unlock();
    }
  }

  private void lock() {
    try {
      if (!lock.tryLock(MAX_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
        throw new ServerException(HTTP_UNAVAILABLE, "The ncloc by language of the instance is being computed. Please try again later.");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while waiting for the ncloc by language of the instance", e);
    }
  }

  private Snapshot compute() {
    long start = system2.now();
    Map<String, Long> nclocByLanguage;
    try {
      nclocByLanguage = Map.copyOf(calculator.compute());
    } catch (RuntimeException e) {
      LOG.warn("Computing the ncloc by language of the instance failed after {} ms", system2.now() - start);
      throw e;
    }
    long end = system2.now();
    logDuration(end - start);
    return new Snapshot(nclocByLanguage, Instant.ofEpochMilli(end));
  }

  private static void logDuration(long durationMs) {
    if (durationMs >= SLOW_COMPUTATION.toMillis()) {
      LOG.warn("Computing the ncloc by language of the instance took {} ms. The scanner engine waits for it, with a default read "
        + "timeout of 60 s", durationMs);
    } else {
      LOG.info("Computed the ncloc by language of the instance in {} ms", durationMs);
    }
  }

  private boolean isFresh(@Nullable Snapshot candidate) {
    return candidate != null && system2.now() - candidate.computedAt().toEpochMilli() < RETENTION.toMillis();
  }

  /**
   * @param nclocByLanguage the ncloc by language key, for the languages that have lines of code
   * @param computedAt when the ncloc was computed
   */
  public record Snapshot(Map<String, Long> nclocByLanguage, Instant computedAt) {
  }
}
