package com.w3wide.resolver

import com.w3wide.resolver.metadata.PomModelMerger
import com.w3wide.resolver.metadata.PomParser
import com.w3wide.resolver.model.Coordinate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PomParserTest {
    @Test
    fun `parses guava-style pom with build plugins executions goals and gradle metadata marker`() {
        val xml = "\uFEFF" + """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <!-- do_not_remove: published-with-gradle-metadata -->
              <modelVersion>4.0.0</modelVersion>
              <parent>
                <groupId>com.google.guava</groupId>
                <artifactId>guava-parent</artifactId>
                <version>33.3.1-android</version>
              </parent>
              <artifactId>guava</artifactId>
              <packaging>bundle</packaging>
              <properties>
                <failureaccess.version>1.0.2</failureaccess.version>
              </properties>
              <dependencyManagement>
                <dependencies>
                  <dependency>
                    <groupId>com.google.code.findbugs</groupId>
                    <artifactId>jsr305</artifactId>
                    <version>3.0.2</version>
                    <exclusions>
                      <exclusion>
                        <groupId>org.example</groupId>
                      </exclusion>
                    </exclusions>
                  </dependency>
                </dependencies>
              </dependencyManagement>
              <dependencies>
                <dependency>
                  <groupId>com.google.guava</groupId>
                  <artifactId>failureaccess</artifactId>
                  <version>${'$'}{failureaccess.version}</version>
                </dependency>
                <dependency>
                  <groupId>com.google.code.findbugs</groupId>
                  <artifactId>jsr305</artifactId>
                </dependency>
                <dependency>
                  <groupId>junit</groupId>
                  <artifactId>junit</artifactId>
                  <version>4.13.2</version>
                  <scope>test</scope>
                </dependency>
              </dependencies>
              <build>
                <resources>
                  <resource><directory>..</directory></resource>
                </resources>
                <plugins>
                  <plugin>
                    <artifactId>maven-resources-plugin</artifactId>
                    <executions>
                      <execution>
                        <id>gradle-module-metadata</id>
                        <goals>
                          <goal>copy-resources</goal>
                        </goals>
                      </execution>
                    </executions>
                  </plugin>
                </plugins>
              </build>
            </project>
        """.trimIndent()

        val pom = PomParser.parse(xml)
        assertTrue(pom.hasGradleMetadataMarker)
        assertEquals("bundle", pom.packaging)
        assertEquals(3, pom.dependencies.size)
        assertEquals(1, pom.dependencyManagement.size)

        val coord = Coordinate("com.google.guava", "guava", "33.3.1-android")
        val props = PomModelMerger.buildProperties(coord, pom, emptyMap(), emptyList())
        val mgmt = PomModelMerger.mergeDependencyManagement(emptyMap(), emptyMap(), pom.dependencyManagement, props)
        val deps = PomModelMerger.normalizeDependencies(coord, pom.dependencies, mgmt, props)

        assertEquals("jar", PomModelMerger.normalizePackagingToExtension(pom.packaging))
        assertEquals("1.0.2", deps[0].coordinate.version)
        assertEquals("3.0.2", deps[1].coordinate.version)
        assertEquals("org.example", deps[1].exclusions.first().groupId)
        assertEquals("*", deps[1].exclusions.first().artifactId)
    }

    @Test
    fun `substitutes embedded properties safely`() {
        val props = mapOf("major" to "2", "minor" to "1")
        assertEquals("2.1.0", PomModelMerger.substituteProperties("${'$'}{major}.${'$'}{minor}.0", props))
    }
}
