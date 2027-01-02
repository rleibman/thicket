import java.io.File
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.sys.process.{Process, ProcessLogger}
import scala.util.Using

/** Builds the documentation site (`sbt docsSite`, see `build.sbt`). */
object DocsSite {

  /** `{{show SignIn.scala}}` on a line of its own: what is between `// show` and `// end` in that recipe. */
  private val Show = """\{\{show (\S+)\}\}""".r

  def build(
    pages:      File,
    recipes:    File,
    out:        File,
    version:    String,
    tool:       Seq[File],
    documented: Seq[File],
    classpath:  Seq[File],
    log:        sbt.util.Logger
  ): File = {
    val root = out.toPath.resolveSibling("site-pages")
    // It reads folders of classes, and answers nothing about a jar.
    val classes = out.toPath.resolveSibling("site-classes")
    Seq(root, classes, out.toPath).foreach(emptied)
    documented.foreach { c =>
      if c.isDirectory then sbt.io.IO.copyDirectory(c, classes.toFile) else sbt.io.IO.unzip(c, classes.toFile)
    }
    val sources = filesUnder(recipes.toPath).map(p => p.getFileName.toString -> p).toMap
    filesUnder(pages.toPath).filterNot(_.startsWith(pages.toPath.resolve("target"))).foreach { page =>
      val to = root.resolve(pages.toPath.relativize(page).toString)
      Files.createDirectories(to.getParent)
      if page.toString.endsWith(".md") then Files.writeString(to, filled(page, sources)) else Files.copy(page, to)
    }
    val command = Seq(
      File(sys.props("java.home"), "bin/java").toString,
      "-Xmx2g",
      "-cp",
      path(tool),
      "dotty.tools.scaladoc.Main",
      "-d",
      out.toString,
      "-siteroot",
      root.toString,
      "-project",
      "Thicket",
      "-project-version",
      version,
      "-snippet-compiler:compile",
      "-source-links:github://rleibman/thicket/main",
      "-social-links:github::https://github.com/rleibman/thicket",
      "-classpath",
      path(classpath),
      classes.toString
    )
    // Its output and its errors are read by a thread each.
    val lines = java.util.concurrent.ConcurrentLinkedQueue[String]()
    val code = Process(command).!(ProcessLogger(l => { val _ = lines.add(l) }))
    val said = lines.asScala.toSeq
    // It answers 0 when a sample in a page does not compile, or names a class that is not there.
    val wrong = code != 0 || said.exists(l => l.contains("Error") || l.contains("Unable to resolve link"))
    if wrong then {
      said.foreach(log.error(_))
      sys.error("the documentation site has mistakes: see above")
    }
    said.foreach(log.debug(_))
    deadLinks(out.toPath) match {
      case Nil   => log.info(s"the documentation site is in $out")
      case links => sys.error(links.mkString("links to pages that are not there:\n  ", "\n  ", ""))
    }
    out
  }

  private def filled(
    page:    Path,
    sources: Map[String, Path]
  ): String =
    Show.replaceAllIn(
      Files.readString(page, UTF_8),
      found => {
        val name = found.group(1)
        val lines = Files.readAllLines(sources.getOrElse(name, sys.error(s"$page shows $name, which is no recipe"))).asScala
        val shown = lines.dropWhile(_ != "// show").drop(1).takeWhile(_ != "// end")
        if shown.isEmpty then sys.error(s"$name has nothing between // show and // end")
        // Compiled and run already, with libraries the pages don't have.
        java.util.regex.Matcher.quoteReplacement(shown.mkString("```scala sc:nocompile\n", "\n", "\n```"))
      }
    )

  /** Links from our own pages to a file that is not in the site. */
  private def deadLinks(out: Path): List[String] = {
    val link = """(?:href|src)="([^"#?:]+)(?:[#?][^"]*)?"""".r
    for {
      page   <- filesUnder(out.resolve("docs")) if page.toString.endsWith(".html")
      target <- link.findAllMatchIn(Files.readString(page, UTF_8)).map(_.group(1)).toSet.toList
      if !Files.exists(page.getParent.resolve(target).normalize)
    } yield s"${out.relativize(page)}: $target"
  }

  private def path(files: Seq[File]): String = files.mkString(File.pathSeparator)

  private def filesUnder(dir: Path): List[Path] =
    Using.resource(Files.walk(dir))(_.iterator.asScala.filter(Files.isRegularFile(_)).toList.sorted)

  private def emptied(dir: Path): Unit = {
    sbt.io.IO.delete(dir.toFile)
    val _ = Files.createDirectories(dir)
  }

}
