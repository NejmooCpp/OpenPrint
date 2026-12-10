package org.openprint.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.IntentCompat
import androidx.print.PrintHelper
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        var initialUri: Uri? = null
        var initialTab = 0

        if (intent?.action == Intent.ACTION_SEND) {
            initialUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            val mime = intent.type ?: initialUri?.let { contentResolver.getType(it) } ?: ""
            initialTab = if (mime.startsWith("image/")) 1 else 0
        }

        setContent {
            MaterialTheme {
                OpenPrintApp(initialUri = initialUri, initialTab = initialTab)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenPrintApp(initialUri: Uri?, initialTab: Int) {
    var selectedTab by remember { mutableIntStateOf(initialTab) }
    var sharedPdfUri by remember { mutableStateOf(if (initialTab == 0) initialUri else null) }
    var sharedImageUri by remember { mutableStateOf(if (initialTab == 1) initialUri else null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("OpenPrint (FOSS • Ad-Free)") }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.PictureAsPdf, contentDescription = null) },
                    label = { Text("PDF") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Image, contentDescription = null) },
                    label = { Text("Photo") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Language, contentDescription = null) },
                    label = { Text("Web") }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            when (selectedTab) {
                0 -> PdfPrintScreen(sharedPdfUri) { sharedPdfUri = it }
                1 -> ImagePrintScreen(sharedImageUri) { sharedImageUri = it }
                2 -> WebPrintScreen()
            }
        }
    }
}

@Composable
fun PdfPrintScreen(selectedUri: Uri?, onUriSelected: (Uri?) -> Unit) {
    val context = LocalContext.current
    var pageIndex by remember { mutableIntStateOf(0) }
    var pageCount by remember { mutableIntStateOf(0) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pageIndex = 0
            onUriSelected(uri)
        }
    }

    LaunchedEffect(selectedUri, pageIndex) {
        if (selectedUri == null) {
            previewBitmap = null
            pageCount = 0
        } else {
            val result = renderPdfPage(context, selectedUri, pageIndex)
            pageCount = result.first
            previewBitmap = result.second
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Button(
            onClick = { picker.launch(arrayOf("application/pdf")) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.PictureAsPdf, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Choose PDF File")
        }

        Spacer(Modifier.height(12.dp))

        if (previewBitmap != null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    bitmap = previewBitmap!!.asImageBitmap(),
                    contentDescription = "PDF Preview",
                    modifier = Modifier.fillMaxSize().padding(8.dp)
                )
            }

            if (pageCount > 1) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(vertical = 8.dp)
                ) {
                    IconButton(
                        enabled = pageIndex > 0,
                        onClick = { pageIndex-- }
                    ) { Icon(Icons.Default.ChevronLeft, contentDescription = "Previous") }

                    Text("Page ${pageIndex + 1} / $pageCount")

                    IconButton(
                        enabled = pageIndex < pageCount - 1,
                        onClick = { pageIndex++ }
                    ) { Icon(Icons.Default.ChevronRight, contentDescription = "Next") }
                }
            }

            Spacer(Modifier.height(8.dp))

            Button(
                onClick = {
                    val printManager = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
                    val jobName = "OpenPrint_Document"
                    printManager.print(jobName, PdfUriPrintAdapter(context, selectedUri!!, jobName), null)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Print, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Print PDF")
            }
        } else {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text("Select a PDF or share one from another app.")
            }
        }
    }
}

@Composable
fun ImagePrintScreen(selectedUri: Uri?, onUriSelected: (Uri?) -> Unit) {
    val context = LocalContext.current
    var fitToPage by remember { mutableStateOf(true) }
    var colorMode by remember { mutableStateOf(true) }
    var landscape by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onUriSelected(uri)
    }

    val previewBitmap = remember(selectedUri) {
        selectedUri?.let {
            try {
                context.contentResolver.openInputStream(it)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            } catch (_: Exception) { null }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Button(
            onClick = { picker.launch(arrayOf("image/*")) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Image, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Choose Photo / Image")
        }

        Spacer(Modifier.height(12.dp))

        if (previewBitmap != null && selectedUri != null) {
            Image(
                bitmap = previewBitmap.asImageBitmap(),
                contentDescription = "Photo Preview",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )

            Spacer(Modifier.height(12.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Fit to Page (off = Fill / Crop)")
                Switch(checked = fitToPage, onCheckedChange = { fitToPage = it })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Color Printing (off = Black & White)")
                Switch(checked = colorMode, onCheckedChange = { colorMode = it })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Landscape Orientation")
                Switch(checked = landscape, onCheckedChange = { landscape = it })
            }

            Spacer(Modifier.height(12.dp))

            Button(
                onClick = {
                    try {
                        val printHelper = PrintHelper(context).apply {
                            scaleMode = if (fitToPage) PrintHelper.SCALE_MODE_FIT else PrintHelper.SCALE_MODE_FILL
                            this.colorMode = if (colorMode) PrintHelper.COLOR_MODE_COLOR else PrintHelper.COLOR_MODE_MONOCHROME
                            orientation = if (landscape) PrintHelper.ORIENTATION_LANDSCAPE else PrintHelper.ORIENTATION_PORTRAIT
                        }
                        printHelper.printBitmap("OpenPrint_Photo", selectedUri)
                    } catch (e: Exception) {
                        Toast.makeText(context, "Print failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Print, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Print Photo")
            }
        } else {
            Spacer(Modifier.height(48.dp))
            Text("Select an image (JPG, PNG, WEBP) to preview and print.")
        }
    }
}

@Composable
fun WebPrintScreen() {
    val context = LocalContext.current
    var urlInput by remember { mutableStateOf("https://example.com") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                singleLine = true,
                label = { Text("Website URL") },
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                val fixed = if (urlInput.startsWith("http")) urlInput else "https://$urlInput"
                urlInput = fixed
                webViewRef?.loadUrl(fixed)
            }) {
                Text("Go")
            }
        }

        Spacer(Modifier.height(8.dp))

        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    webViewClient = WebViewClient()
                    loadUrl(urlInput)
                    webViewRef = this
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = {
                val wv = webViewRef ?: return@Button
                val printManager = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
                val adapter = wv.createPrintDocumentAdapter("OpenPrint_WebPage")
                printManager.print("OpenPrint_WebPage", adapter, PrintAttributes.Builder().build())
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Print, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Print Web Page")
        }
    }
}

private fun renderPdfPage(context: Context, uri: Uri, pageIndex: Int): Pair<Int, Bitmap?> {
    return try {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val count = renderer.pageCount
                if (count == 0 || pageIndex >= count) return Pair(count, null)
                renderer.openPage(pageIndex).use { page ->
                    val width = (page.width * 2).coerceAtMost(1600)
                    val height = (page.height * 2).coerceAtMost(2200)
                    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    Canvas(bmp).drawColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    Pair(count, bmp)
                }
            }
        } ?: Pair(0, null)
    } catch (_: Exception) {
        Pair(0, null)
    }
}

class PdfUriPrintAdapter(
    private val context: Context,
    private val pdfUri: Uri,
    private val jobName: String
) : PrintDocumentAdapter() {

    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback,
        extras: Bundle?
    ) {
        if (cancellationSignal?.isCanceled == true) {
            callback.onLayoutCancelled()
            return
        }
        val info = PrintDocumentInfo.Builder(jobName)
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
            .build()
        callback.onLayoutFinished(info, true)
    }

    override fun onWrite(
        pages: Array<out PageRange>?,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal?,
        callback: WriteResultCallback
    ) {
        try {
            if (cancellationSignal?.isCanceled == true) {
                callback.onWriteCancelled()
                return
            }
            context.contentResolver.openInputStream(pdfUri)?.use { input ->
                FileOutputStream(destination.fileDescriptor).use { output ->
                    input.copyTo(output)
                }
            }
            callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (e: Exception) {
            callback.onWriteFailed(e.message)
        }
    }
}