package com.silversky.skywatch.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import com.silversky.core.logger.Logger
import com.silversky.core.smb.SmbClient

@UnstableApi
class SmbDataSourceFactory(
    private val smbClientProvider: () -> SmbClient?,
    private val logger: Logger,
) : DataSource.Factory {

  override fun createDataSource(): DataSource {
    val client = smbClientProvider() ?: throw IllegalStateException("SmbClient is not connected")
    val dataSource =
        SmbDataSource(
            smbClient = client,
            logger = logger,
        )
    return dataSource
  }
}
