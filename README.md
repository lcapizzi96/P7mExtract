# P7mExtract

A program to automate the extraction of PDF content and the associated signatures from one or more `.p7m` files.

The method relies on the open-source [DSS project](https://github.com/esig/dss) of the European Union.

## Preparation

1. Download the DSS `.jar` file. You can find it [here](https://ec.europa.eu/digital-building-blocks/DSS/webapp-demo/signature-standalone); it is `dss-app.jar`, inside the compressed folder.
2. Select a working folder and copy `P7mExtract.java` there. Create a folder `..\input` in your working folder and copy `dss-app.jar` there.
3. Make sure the Java JDK is installed. You also need to add the folder `[Java]\bin\` (the one containing `java.exe` and `javac.exe`, if you use Windows) to the `Path` environment variable.

## Compilation

1. Compile the `.java` class. Open your working folder in the terminal and run:

   ```bash
   javac -cp "DSS/dss-app-complete-windows-x64/dss-app.jar" P7mExtract.java
   ```

2. Create the `.jar` file by running:

   ```bash
   jar cfe p7m_extract.jar P7mExtract P7mExtract.class
   ```

   Then copy the new file `p7m_extract.jar` into `../input`.

3. Create the `.exe` file by running:

   ```bat
   jpackage --type app-image ^
     --name P7mExtract ^
     --input input ^
     --main-jar p7m_extract.jar ^
     --main-class P7mExtract ^
     --win-console
   ```

   This will generate the file `P7mExtract.exe` inside a new folder named `P7mExtract`.

## Usage

Open the `P7mExtract` folder from your terminal and run:

```bash
P7mExtract [FILE or FOLDER]
```

For each `[FILE].p7m`, this will generate its PDF content `[FILE].pdf` and the report `[FILE]_report.pdf`.

## AI Statement

The `.java` file was generated with the assistance of Gemini.
