import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Stream;
import javax.xml.transform.sax.SAXResult;

import org.apache.fop.apps.FopFactory;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.multipdf.PDFMergerUtility;

import eu.europa.esig.dss.model.DSSDocument;
import eu.europa.esig.dss.model.FileDocument;
import eu.europa.esig.dss.service.crl.OnlineCRLSource;
import eu.europa.esig.dss.service.http.commons.CommonsDataLoader;
import eu.europa.esig.dss.service.http.commons.FileCacheDataLoader;
import eu.europa.esig.dss.service.ocsp.OnlineOCSPSource;
import eu.europa.esig.dss.simplereport.SimpleReport;
import eu.europa.esig.dss.simplereport.SimpleReportFacade;
import eu.europa.esig.dss.spi.tsl.TrustedListsCertificateSource;
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier;
import eu.europa.esig.dss.spi.x509.KeyStoreCertificateSource;
import eu.europa.esig.dss.spi.x509.aia.DefaultAIASource;
import eu.europa.esig.dss.tsl.function.OfficialJournalSchemeInformationURI;
import eu.europa.esig.dss.tsl.function.SchemeTerritoryOtherTSLPointer;
import eu.europa.esig.dss.tsl.job.TLValidationJob;
import eu.europa.esig.dss.tsl.source.LOTLSource;
import eu.europa.esig.dss.validation.SignedDocumentValidator;
import eu.europa.esig.dss.validation.reports.Reports;

public class P7mExtract {

    private static final String LOTL_URL = "https://ec.europa.eu/tools/lotl/eu-lotl.xml";
    private static final String OJ_URL = "https://eur-lex.europa.eu/legal-content/EN/TXT/?uri=uriserv:OJ.C_.2019.276.01.0001.01.ENG";
    private static final String COUNTRY = "IT";
    private static final int MAX_LEVELS = 20;

    private static final Path ROOT = Paths.get("").toAbsolutePath();
    private static final Path TL_CACHE = ROOT.resolve("tl_cache");

    private static void log(Path logFile, String name, String msg) {
        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        String line = ts + " [" + name + "] " + msg;
        System.out.println(line);
        try {
            Files.writeString(logFile, line + System.lineSeparator(),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {}
    }

    private static CommonCertificateVerifier buildVerifier(boolean offline) throws Exception {
        LOTLSource lotl = new LOTLSource();
        lotl.setUrl(LOTL_URL);
        try (InputStream ksStream = P7mExtract.class.getResourceAsStream("/keystore.p12")) {
            if (ksStream == null) {
                throw new FileNotFoundException("keystore.p12 non trovato nel classpath.");
            }
            lotl.setCertificateSource(new KeyStoreCertificateSource(ksStream, "PKCS12", "dss-password".toCharArray()));
        }
        lotl.setSigningCertificatesAnnouncementPredicate(new OfficialJournalSchemeInformationURI(OJ_URL));
        lotl.setPivotSupport(true);
        lotl.setTlPredicate(new SchemeTerritoryOtherTSLPointer(COUNTRY));

        Files.createDirectories(TL_CACHE);
        FileCacheDataLoader dl = new FileCacheDataLoader(new CommonsDataLoader());
        dl.setCacheExpirationTime(24L * 3600 * 1000);
        dl.setFileCacheDirectory(TL_CACHE.toFile());

        TrustedListsCertificateSource tlSrc = new TrustedListsCertificateSource();
        TLValidationJob job = new TLValidationJob();
        job.setListOfTrustedListSources(lotl);
        job.setTrustedListCertificateSource(tlSrc);
        job.setOnlineDataLoader(dl);
        job.onlineRefresh();

        if (tlSrc.getNumberOfCertificates() == 0) {
            throw new IllegalStateException("Trust list non caricata (0 certificati).");
        }

        CommonCertificateVerifier cv = new CommonCertificateVerifier();
        cv.setTrustedCertSources(tlSrc);
        if (!offline) {
            cv.setCrlSource(new OnlineCRLSource());
            cv.setOcspSource(new OnlineOCSPSource());
            cv.setAIASource(new DefaultAIASource());
        }
        return cv;
    }

    private static byte[] generatePdfReport(Reports reports) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        var fop = FopFactory.newInstance(new File(".").toURI()).newFop("application/pdf", out);
        SimpleReportFacade.newFacade()
                .generatePdfReport(reports.getXmlSimpleReport(), new SAXResult(fop.getDefaultHandler()));
        return out.toByteArray();
    }

    private static String stripExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return (dot > 0) ? fileName.substring(0, dot) : fileName;
    }

    private static void processFile(Path src, Path logFile, CommonCertificateVerifier cv, Date when, boolean makeReport) {
        String name = src.getFileName().toString();
        log(logFile, name, "START");
        Path tmp = null;
        try {
            tmp = Files.createTempDirectory("p7m_");
            Path cur = tmp.resolve("L0");
            Files.copy(src, cur, StandardCopyOption.REPLACE_EXISTING);

            List<byte[]> pdfReports = new ArrayList<>();
            int nlev = 0, nsig = 0;


            for (int lvl = 1; lvl <= MAX_LEVELS; lvl++) {
                SignedDocumentValidator v;
                try {
                    FileDocument doc = new FileDocument(cur.toFile());
                    doc.setName(lvl == 1 ? name : name + " (liv. " + lvl + ")");
                    v = SignedDocumentValidator.fromDocument(doc);
                } catch (Exception e) {
                    break; // Non è più un documento firmato / CMS
                }

                
                
                v.setCertificateVerifier(cv);
                if (when != null) v.setValidationTime(when);

                String firstSigId;
                if (makeReport) {

                    Reports reports = v.validateDocument();
                    SimpleReport sr = reports.getSimpleReport();
                    List<String> ids = sr.getSignatureIdList();
                    if (ids.isEmpty()) break;

                    nlev++;
                    nsig += ids.size();
                    for (String id : ids) {
                        log(logFile, name, "  livello " + lvl + ": " + id + " "
                                + sr.getIndication(id) + " " + sr.getSignatureQualification(id));
                    }

                    pdfReports.add(generatePdfReport(reports));
                    firstSigId = ids.get(0);
                } else {
                    // Sola estrazione: legge gli ID firma senza validare né usare la trust list
                    var sigs = v.getSignatures();
                    if (sigs.isEmpty()) break;

                    nlev++;
                    nsig += sigs.size();
                    log(logFile, name, "  livello " + lvl + ": estratte " + sigs.size() + " firme (verifica saltata)");
                    firstSigId = sigs.get(0).getId();
                }

                List<DSSDocument> originals = v.getOriginalDocuments(firstSigId);
                if (originals.isEmpty()) {
                    log(logFile, name, "  livello " + lvl + ": nessun contenuto estraibile");
                    break;
                }
                Path next = tmp.resolve("L" + lvl);
                originals.get(0).save(next.toString());
                cur = next;
            }

            byte[] data = Files.readAllBytes(cur);
            boolean isPdf = data.length >= 4 && data[0] == '%' && data[1] == 'P' && data[2] == 'D' && data[3] == 'F';
            String ext = isPdf ? ".pdf" : ".bin";
            String base = name.toLowerCase().endsWith(".p7m") ? stripExtension(name) : name;
            String outName = base.toLowerCase().endsWith(ext) ? base : base + ext;
            Files.write(src.getParent().resolve(outName), data);

            if (makeReport && !pdfReports.isEmpty()) {
                PDFMergerUtility merger = new PDFMergerUtility();
                Path rep = src.getParent().resolve(stripExtension(name) + "_report.pdf");
                merger.setDestinationFileName(rep.toString());
                for (byte[] r : pdfReports) {
                    merger.addSource(new RandomAccessReadBuffer(r));
                }
                merger.mergeDocuments(IOUtils.createMemoryOnlyStreamCache());
            }

            log(logFile, name, "END livelli=" + nlev + " firme=" + nsig + " -> " + outName);
        } catch (Exception e) {
            log(logFile, name, "ERRORE: " + e.getMessage());
        } finally {
            if (tmp != null) {
                try (Stream<Path> stream = Files.walk(tmp)) {
                    stream.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                } catch (IOException ignored) {}
            }
        }
    }

    public static void main(String[] args) {
        if (args.length == 0) {
            System.out.println("Uso: P7mExtract <FILE.p7m | CARTELLA> [--date YYYY-MM-DD[THH:MM]] [--offline] [--no-report]");
            System.exit(1);
        }

        Path target = Paths.get(args[0]).toAbsolutePath().normalize();
        Date when = null;
        boolean offline = false;
        boolean makeReport = true;

        for (int i = 1; i < args.length; i++) {
            switch (args[i]) {
                case "--offline" -> offline = true;
                case "--no-report" -> makeReport = false;
                case "--date" -> {
                    if (i + 1 < args.length) {
                        String d = args[++i];
                        LocalDateTime ldt = d.contains("T")
                                ? LocalDateTime.parse(d)
                                : LocalDate.parse(d).atStartOfDay();
                        when = Date.from(ldt.atZone(ZoneId.systemDefault()).toInstant());
                    }
                }
            }
        }

        List<Path> files = new ArrayList<>();
        Path logDir;
        if (Files.isDirectory(target)) {
            logDir = target;
            try (Stream<Path> stream = Files.list(target)) {
                stream.filter(p -> Files.isRegularFile(p) && p.toString().toLowerCase().endsWith(".p7m"))
                      .sorted()
                      .forEach(files::add);
            } catch (IOException e) {
                System.err.println("ERRORE lettura cartella: " + e.getMessage());
                System.exit(1);
            }
        } else {
            logDir = target.getParent();
            files.add(target);
        }

        Path logFile = logDir.resolve("LOG.txt");
        if (files.isEmpty()) {
            log(logFile, "BATCH", "Nessun file .p7m trovato in " + target);
            System.exit(0);
        }

        try {
            log(logFile, "BATCH", "Inizializzazione trust list (offline=" + offline + ") per " + files.size() + " file...");
            
            //The trust list is initialized only if the report is required
            CommonCertificateVerifier cv;
            if (makeReport) {
                log(logFile, "BATCH", "Inizializzazione trust list (offline=" + offline + ") per " + files.size() + " file...");
                cv = buildVerifier(offline);
            } else {
                log(logFile, "BATCH", "Modalità solo estrazione (no-report): trust list non caricata.");
                cv = new CommonCertificateVerifier();
            }

            for (Path f : files) {
                processFile(f, logFile, cv, when, makeReport);
            }

            log(logFile, "BATCH", "Completato: elaborati " + files.size() + " file.");
            System.exit(0);
        } catch (Exception e) {
            log(logFile, "BATCH", "ERRORE CRITICO: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}
