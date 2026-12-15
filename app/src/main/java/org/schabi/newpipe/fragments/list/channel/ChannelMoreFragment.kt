package org.schabi.newpipe.fragments.list.channel

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.evernote.android.state.State
import org.schabi.newpipe.BaseFragment
import org.schabi.newpipe.databinding.FragmentChannelMoreBinding
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.external_communication.ShareUtils

class ChannelMoreFragment : BaseFragment() {

    @State
    @JvmField
    var channelName: String = ""

    @State
    @JvmField
    var description: String = ""

    @State
    @JvmField
    var channelUrl: String = ""

    @State
    @JvmField
    var subscriberCount: Long = -1L

    @State
    @JvmField
    var tags: ArrayList<String> = arrayListOf()

    private var binding: FragmentChannelMoreBinding? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val b = FragmentChannelMoreBinding.inflate(inflater, container, false)
        binding = b
        return b.root
    }

    override fun initViews(rootView: View, savedInstanceState: Bundle?) {
        super.initViews(rootView, savedInstanceState)
        setTitle(channelName)
        val b = binding ?: return

        b.ytMoreDescription.text = description.ifBlank { "No description available." }

        val displayUrl = channelUrl
            .removePrefix("https://")
            .removePrefix("http://")
        b.ytMoreUrlText.text = displayUrl
        b.ytMoreUrlRow.visibility = if (displayUrl.isNotBlank()) View.VISIBLE else View.GONE
        b.ytMoreUrlRow.setOnClickListener {
            if (channelUrl.isNotBlank()) {
                ShareUtils.openUrlInBrowser(requireContext(), channelUrl)
            }
        }

        if (subscriberCount >= 0) {
            b.ytMoreSubsRow.visibility = View.VISIBLE
            b.ytMoreSubsText.text =
                "${Localization.localizeNumber(subscriberCount)} subscribers"
        } else {
            b.ytMoreSubsRow.visibility = View.GONE
        }

        if (tags.isNotEmpty()) {
            b.ytMoreTagsRow.visibility = View.VISIBLE
            b.ytMoreTagsText.text = tags.joinToString(" • ")
        } else {
            b.ytMoreTagsRow.visibility = View.GONE
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        binding = null
    }

    companion object {
        @JvmStatic
        fun getInstance(info: ChannelInfo): ChannelMoreFragment {
            return ChannelMoreFragment().apply {
                channelName = info.name ?: ""
                description = info.description ?: ""
                channelUrl = info.originalUrl ?: info.url ?: ""
                subscriberCount = info.subscriberCount
                tags = ArrayList(info.tags ?: emptyList())
            }
        }
    }
}
