"""Lädt spiel/ per FTPS nach <FTP_DIR>/silvester/ oder entfernt diesen Ordner wieder. Fasst sonst nichts an."""
import ftplib, os, pathlib, sys

ORDNER, KENNUNG = 'silvester', 'runde.inc.php'
modus = sys.argv[1]
assert modus in ('hochladen', 'entfernen')
ftp = ftplib.FTP_TLS(timeout=60)
ftp.connect(os.environ['FTP_HOST'], int(os.environ.get('FTP_PORT') or 21))
ftp.login(os.environ['FTP_USER'], os.environ['FTP_PASSWORD'])
ftp.prot_p()
ftp.encoding = 'utf-8'
ftp.cwd(os.environ.get('FTP_DIR') or '.')


def namen():
    return [n for n in (x.rsplit('/', 1)[-1] for x in ftp.nlst()) if n not in ('.', '..')]


def leeren():
    # .htaccess taucht je nach Server nicht in der Liste auf, der Ordner wäre dann nicht leer.
    for n in sorted({*namen(), '.htaccess'}):
        try:
            ftp.cwd(n)
        except ftplib.error_perm:
            try:
                ftp.delete(n)
            except ftplib.error_perm:
                if n != '.htaccess':
                    raise
        else:
            leeren()
            ftp.cwd('..')
            ftp.rmd(n)


da = ORDNER in namen()
if da:
    ftp.cwd(ORDNER)
    inhalt = namen()
    if inhalt and KENNUNG not in inhalt:
        sys.exit(f'Den Ordner {ORDNER} gibt es schon und er gehört nicht zum Spiel. Abbruch, nichts geändert.')
if modus == 'entfernen':
    if da:
        leeren()
        ftp.cwd('..')
        ftp.rmd(ORDNER)
    print('Ordner entfernt.' if da else 'Es war kein Ordner da.')
else:
    if not da:
        ftp.mkd(ORDNER)
        ftp.cwd(ORDNER)
    wurzel = pathlib.Path('spiel')
    # Die Kennung zuerst, damit auch ein abgebrochener Upload als eigener Ordner erkannt wird.
    for f in sorted((p for p in wurzel.rglob('*') if p.is_file()), key=lambda p: p.name != KENNUNG):
        teile = f.relative_to(wurzel).parts
        for t in teile[:-1]:
            if t not in namen():
                ftp.mkd(t)
            ftp.cwd(t)
        with f.open('rb') as h:
            ftp.storbinary(f'STOR {f.name}', h)
        for _ in teile[:-1]:
            ftp.cwd('..')
        print('hochgeladen:', '/'.join(teile))
ftp.quit()
