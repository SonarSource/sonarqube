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
package org.sonar.server.platform.web;

import com.google.common.annotations.VisibleForTesting;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.InvalidPathException;
import java.nio.file.Paths;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.annotation.CheckForNull;
import org.apache.catalina.connector.ClientAbortException;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonar.core.extension.CoreExtensionRepository;
import org.sonar.core.platform.PluginInfo;
import org.sonar.core.platform.PluginRepository;
import org.sonar.server.platform.PlatformImpl;
import org.sonar.server.plugins.ServerPluginRepository;
import org.sonarqube.ws.MediaTypes;

import static jakarta.servlet.http.HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
import static jakarta.servlet.http.HttpServletResponse.SC_NOT_FOUND;
import static java.lang.String.format;

public class StaticResourcesServlet extends HttpServlet {

  private static final Logger LOG = LoggerFactory.getLogger(StaticResourcesServlet.class);
  private static final long serialVersionUID = -2577454614650178426L;
  private static final String STATIC_FOLDER = "static/";
  private static final String RESOURCES_FOLDER = "resources/";

  private final transient System system;

  @VisibleForTesting
  StaticResourcesServlet(System system) {
    this.system = system;
  }

  public StaticResourcesServlet() {
    this.system = new System();
  }

  @Override
  public void doGet(HttpServletRequest request, HttpServletResponse response) {
    String pluginKey = getPluginKey(request);
    String resourceSubPath = getResourcePath(request);
    if (resourceSubPath == null) {
      silentlySendError(response, SC_NOT_FOUND);
      return;
    }
    String resource = null;
    InputStream in = null;
    OutputStream out = null;
    try {
      CoreExtensionRepository coreExtensionRepository = system.getCoreExtensionRepository();
      ServerPluginRepository pluginRepository = system.getPluginRepository();

      boolean coreExtension = coreExtensionRepository.isInstalled(pluginKey);
      if (!coreExtension && !pluginRepository.hasPlugin(pluginKey)) {
        silentlySendError(response, SC_NOT_FOUND);
        return;
      }

      PluginInfo pluginInfo = coreExtension ? null : pluginRepository.getPluginInfo(pluginKey);
      if (pluginInfo != null && pluginInfo.isZipPackaging()) {
        resource = RESOURCES_FOLDER + resourceSubPath;
        // read from the deploy-dir resources archive, not pluginInfo.getNonNullJarFile(), which can have been
        // moved away by an uninstall while the server is still up - see ExplodedPlugin#getResourcesArchive()
        File resourcesArchive = pluginRepository.getPlugin(pluginKey).getResourcesArchive();
        in = resourcesArchive == null ? null : system.openZipPluginResourceStream(resourcesArchive, resource);
      } else {
        resource = normalizeAndValidate(STATIC_FOLDER + resourceSubPath, STATIC_FOLDER);
        if (resource == null) {
          silentlySendError(response, SC_NOT_FOUND);
          return;
        }
        in = openStaticResourceStream(pluginRepository, pluginKey, coreExtension, resource);
      }
      if (in == null) {
        silentlySendError(response, SC_NOT_FOUND);
        return;
      }

      // mime type must be set before writing response body
      completeContentType(response, resource);
      out = response.getOutputStream();
      IOUtils.copy(in, out);
    } catch (ClientAbortException e) {
      LOG.trace("Client canceled loading resource [{}] from plugin [{}]: {}", resource, pluginKey, e);
    } catch (Exception e) {
      LOG.error(format("Unable to load resource [%s] from plugin [%s]", resource, pluginKey), e);
      silentlySendError(response, SC_INTERNAL_SERVER_ERROR);
    } finally {
      IOUtils.closeQuietly(in);
      IOUtils.closeQuietly(out);
    }
  }

  private InputStream openStaticResourceStream(ServerPluginRepository pluginRepository, String pluginKey, boolean coreExtension, String resource) throws IOException {
    if (coreExtension) {
      return system.openCoreExtensionResourceStream(resource);
    }
    return system.openPluginResourceStream(pluginKey, resource, pluginRepository);
  }

  /**
   * Canonicalizes {@code resource} and returns it only if it's still located within {@code expectedFolder},
   * to protect the classloader resource lookups in {@link System#openPluginResourceStream} and
   * {@link System#openCoreExtensionResourceStream} against path traversal.
   */
  @CheckForNull
  @VisibleForTesting
  static String normalizeAndValidate(String resource, String expectedFolder) {
    String normalized;
    try {
      // backslashes must be converted to '/' before normalizing: on Linux, "a\..\b" is a single path
      // segment that normalize() leaves untouched, so converting afterwards would uncover an
      // unresolved ".." segment
      normalized = Paths.get(resource.replace('\\', '/')).normalize().toString().replace('\\', '/');
    } catch (InvalidPathException e) {
      // characters such as ':' are legal, unencoded, in a URI path but rejected by the platform's Path parser
      return null;
    }
    return normalized.startsWith(expectedFolder) ? normalized : null;
  }

  private void silentlySendError(HttpServletResponse response, int error) {
    if (system.isCommitted(response)) {
      LOG.trace("Response is committed. Cannot send error response code {}", error);
      return;
    }
    try {
      system.sendError(response, error);
    } catch (IOException e) {
      LOG.trace("Failed to send error code {}: {}", error, e);
    }
  }

  /**
   * @return part of request URL after servlet path
   */
  private static String getPluginKeyAndResourcePath(HttpServletRequest request) {
    return StringUtils.substringAfter(request.getRequestURI(), request.getContextPath() + request.getServletPath() + "/");
  }

  private static String getPluginKey(HttpServletRequest request) {
    return StringUtils.substringBefore(getPluginKeyAndResourcePath(request), "/");
  }

  /**
   * @return the part of the request path after the plugin key, with no leading "/" - see
   * {@link Class#resolveName(String)}. Returns null if the path contains traversal sequences.
   */
  @CheckForNull
  private static String getResourcePath(HttpServletRequest request) {
    String resourceSubPath = StringUtils.substringAfter(getPluginKeyAndResourcePath(request), "/");
    if (resourceSubPath.contains("..")) {
      return null;
    }
    return resourceSubPath;
  }

  private static void completeContentType(HttpServletResponse response, String filename) {
    response.setContentType(MediaTypes.getByFilename(filename));
  }

  static class System {
    ServerPluginRepository getPluginRepository() {
      return PlatformImpl.getInstance().getContainer().getComponentByType(ServerPluginRepository.class);
    }

    CoreExtensionRepository getCoreExtensionRepository() {
      return PlatformImpl.getInstance().getContainer().getComponentByType(CoreExtensionRepository.class);
    }

    /**
     * Opens a stream on a resource provided by the given plugin.
     *
     * @throws IOException overriding implementations may fail while opening the resource stream
     */
    @CheckForNull
    InputStream openPluginResourceStream(String pluginKey, String resource, PluginRepository pluginRepository) throws IOException {
      ClassLoader pluginClassLoader = pluginRepository.getPluginInstance(pluginKey).getClass().getClassLoader();
      return pluginClassLoader.getResourceAsStream(resource);
    }

    @CheckForNull
    InputStream openCoreExtensionResourceStream(String resource) {
      return getClass().getClassLoader().getResourceAsStream(resource);
    }

    /**
     * Reads a {@code resources/**} entry straight out of a ZIP-packaged plugin's deploy-dir
     * resources archive, since it's never on the classpath (only its nested {@code plugin/*.jar} is).
     */
    @CheckForNull
    InputStream openZipPluginResourceStream(File archive, String resource) throws IOException {
      ZipFile zip = new ZipFile(archive);
      try {
        ZipEntry entry = zip.getEntry(resource);
        if (entry == null || entry.isDirectory()) {
          zip.close();
          return null;
        }
        return new ZipEntryInputStream(zip, zip.getInputStream(entry));
      } catch (IOException | RuntimeException e) {
        zip.close();
        throw e;
      }
    }

    boolean isCommitted(HttpServletResponse response) {
      return response.isCommitted();
    }

    void sendError(HttpServletResponse response, int error) throws IOException {
      response.sendError(error);
    }
  }

  /**
   * Closes the backing {@link ZipFile} when the entry's stream itself is closed, so callers that
   * only ever {@code close()} the returned {@link InputStream} (as {@link #doGet} does) don't
   * leak the zip file handle.
   */
  private static final class ZipEntryInputStream extends FilterInputStream {
    private final ZipFile zipFile;

    private ZipEntryInputStream(ZipFile zipFile, InputStream in) {
      super(in);
      this.zipFile = zipFile;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
      return in.read(b, off, len);
    }

    @Override
    public void close() throws IOException {
      try {
        super.close();
      } finally {
        zipFile.close();
      }
    }
  }
}
