package dev.spikeysanju.expensetracker.view.dashboard

import action
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import dev.spikeysanju.expensetracker.R
import dev.spikeysanju.expensetracker.data.local.datastore.UIModeImpl
import dev.spikeysanju.expensetracker.data.local.dao.InvestmentDao
import dev.spikeysanju.expensetracker.databinding.FragmentDashboardBinding
import dev.spikeysanju.expensetracker.model.InvestmentInput
import dev.spikeysanju.expensetracker.model.Transaction
import dev.spikeysanju.expensetracker.network.OpenRouterService
import dev.spikeysanju.expensetracker.repo.InvestmentRepository
import dev.spikeysanju.expensetracker.services.exportcsv.CreateCsvContract
import dev.spikeysanju.expensetracker.services.exportcsv.OpenCsvContract
import dev.spikeysanju.expensetracker.utils.viewState.ExportState
import dev.spikeysanju.expensetracker.utils.viewState.ViewState
import dev.spikeysanju.expensetracker.view.adapter.TransactionAdapter
import dev.spikeysanju.expensetracker.view.base.BaseFragment
import dev.spikeysanju.expensetracker.view.invest.InvestmentInputBottomSheet
import dev.spikeysanju.expensetracker.view.main.viewmodel.InvestmentViewModel
import dev.spikeysanju.expensetracker.view.main.viewmodel.TransactionViewModel
import hide
import indianRupee
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import show
import snack
import javax.inject.Inject
import kotlin.math.abs

@AndroidEntryPoint
class DashboardFragment :
    BaseFragment<FragmentDashboardBinding, TransactionViewModel>() {

    private lateinit var transactionAdapter: TransactionAdapter
    override val viewModel: TransactionViewModel by activityViewModels()

    // ── Hilt injects the DAO directly — no Application class reference needed ─
    @Inject
    lateinit var investmentDao: InvestmentDao

    @Inject
    lateinit var themeManager: UIModeImpl

    // ── InvestmentViewModel built lazily after Hilt has injected investmentDao ─
    private val investmentViewModel: InvestmentViewModel by activityViewModels {
        InvestmentViewModel.Factory(
            InvestmentRepository(
                investmentDao,
                OpenRouterService()
            )
        )
    }

    private val csvCreateRequestLauncher =
        registerForActivityResult(CreateCsvContract()) { uri: Uri? ->
            if (uri != null) {
                exportCSV(uri)
            } else {
                binding.root.snack(string = R.string.failed_transaction_export)
            }
        }

    private val previewCsvRequestLauncher = registerForActivityResult(OpenCsvContract()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupRV()
        initViews()
        observeFilter()
        observeTransaction()
        swipeToDelete()
        setupInvestmentAdvisor()
    }

    // ── Investment Advisor ────────────────────────────────────────────────────

    private fun setupInvestmentAdvisor() {
        binding.fabInvestAdvisor.setOnClickListener {
            InvestmentInputBottomSheet
                .newInstance(getCurrentTotalBalance())
                .show(childFragmentManager, InvestmentInputBottomSheet.TAG)
        }

        // ← ADD THIS
        binding.fabInvestHistory.setOnClickListener {
            findNavController().navigate(
                R.id.action_dashboardFragment_to_investmentHistoryFragment
            )
        }

        childFragmentManager.setFragmentResultListener(
            InvestmentInputBottomSheet.REQUEST_KEY,
            viewLifecycleOwner
        ) { _, bundle ->
            @Suppress("DEPRECATION")
            val input = bundle.getSerializable(InvestmentInputBottomSheet.KEY_INPUT)
                    as? InvestmentInput
            input?.let {
                investmentViewModel.analyzePortfolio(it)
                findNavController().navigate(
                    R.id.action_dashboardFragment_to_investmentChatFragment
                )
            }
        }
    }

    /** Reads income − expense from the currently displayed TextViews. */
    private fun getCurrentTotalBalance(): Double {
        return try {
            val income = binding.incomeCardView.total.text
                .toString().replace("[^0-9.]".toRegex(), "").toDoubleOrNull() ?: 0.0
            val expense = binding.expenseCardView.total.text
                .toString().replace("[^0-9.]".toRegex(), "").toDoubleOrNull() ?: 0.0
            income - expense
        } catch (e: Exception) {
            0.0
        }
    }

    // ── Existing code — unchanged ─────────────────────────────────────────────

    private fun observeFilter() = with(binding) {
        lifecycleScope.launchWhenCreated {
            viewModel.transactionFilter.collect { filter ->
                when (filter) {
                    "Overall" -> {
                        totalBalanceView.totalBalanceTitle.text =
                            getString(R.string.text_total_balance)
                        totalIncomeExpenseView.show()
                        incomeCardView.totalTitle.text = getString(R.string.text_total_income)
                        expenseCardView.totalTitle.text = getString(R.string.text_total_expense)
                        expenseCardView.totalIcon.setImageResource(R.drawable.ic_expense)
                    }
                    "Income" -> {
                        totalBalanceView.totalBalanceTitle.text =
                            getString(R.string.text_total_income)
                        totalIncomeExpenseView.hide()
                    }
                    "Expense" -> {
                        totalBalanceView.totalBalanceTitle.text =
                            getString(R.string.text_total_expense)
                        totalIncomeExpenseView.hide()
                    }
                }
                viewModel.getAllTransaction(filter)
            }
        }
    }

    private fun setupRV() = with(binding) {
        transactionAdapter = TransactionAdapter()
        transactionRv.apply {
            adapter = transactionAdapter
            layoutManager = LinearLayoutManager(activity)
        }
    }

    private fun swipeToDelete() {
        val itemTouchHelperCallback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder,
            ): Boolean = true

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val position = viewHolder.adapterPosition
                val transaction = transactionAdapter.differ.currentList[position]
                val transactionItem = Transaction(
                    transaction.title,
                    transaction.amount,
                    transaction.transactionType,
                    transaction.tag,
                    transaction.date,
                    transaction.note,
                    transaction.createdAt,
                    transaction.id
                )
                viewModel.deleteTransaction(transactionItem)
                Snackbar.make(
                    binding.root,
                    getString(R.string.success_transaction_delete),
                    Snackbar.LENGTH_LONG
                ).apply {
                    setAction(getString(R.string.text_undo)) {
                        viewModel.insertTransaction(transactionItem)
                    }
                    show()
                }
            }
        }
        ItemTouchHelper(itemTouchHelperCallback).attachToRecyclerView(binding.transactionRv)
    }

    private fun onTotalTransactionLoaded(transaction: List<Transaction>) = with(binding) {
        val (totalIncome, totalExpense) = transaction.partition { it.transactionType == "Income" }
        val income = totalIncome.sumOf { it.amount }
        val expense = totalExpense.sumOf { it.amount }
        incomeCardView.total.text = "+ ".plus(indianRupee(income))
        expenseCardView.total.text = "- ".plus(indianRupee(expense))
        totalBalanceView.totalBalance.text = indianRupee(income - expense)
    }

    private fun observeTransaction() = lifecycleScope.launchWhenStarted {
        viewModel.uiState.collect { uiState ->
            when (uiState) {
                is ViewState.Loading -> {}
                is ViewState.Success -> {
                    showAllViews()
                    onTransactionLoaded(uiState.transaction)
                    onTotalTransactionLoaded(uiState.transaction)
                }
                is ViewState.Error -> {
                    binding.root.snack(string = R.string.text_error)
                }
                is ViewState.Empty -> {
                    hideAllViews()
                }
            }
        }
    }

    private fun showAllViews() = with(binding) {
        dashboardGroup.show()
        emptyStateLayout.hide()
        transactionRv.show()
    }

    private fun hideAllViews() = with(binding) {
        dashboardGroup.hide()
        emptyStateLayout.show()
    }

    private fun onTransactionLoaded(list: List<Transaction>) =
        transactionAdapter.differ.submitList(list)

    private fun initViews() = with(binding) {
        btnAddTransaction.setOnClickListener {
            findNavController().navigate(R.id.action_dashboardFragment_to_addTransactionFragment)
        }

        mainDashboardScrollView.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { _, sX, sY, oX, oY ->
                if (abs(sY - oY) > 10) {
                    when {
                        sY > oY -> btnAddTransaction.hide()
                        oY > sY -> btnAddTransaction.show()
                    }
                }
            }
        )

        transactionAdapter.setOnItemClickListener {
            val bundle = Bundle().apply { putSerializable("transaction", it) }
            findNavController().navigate(
                R.id.action_dashboardFragment_to_transactionDetailsFragment,
                bundle
            )
        }
    }

    override fun getViewBinding(
        inflater: LayoutInflater,
        container: ViewGroup?
    ) = FragmentDashboardBinding.inflate(inflater, container, false)

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        inflater.inflate(R.menu.menu_ui, menu)

        val item = menu.findItem(R.id.spinner)
        val spinner = item.actionView as Spinner

        val adapter = ArrayAdapter.createFromResource(
            applicationContext(),
            R.array.allFilters,
            R.layout.item_filter_dropdown
        )
        adapter.setDropDownViewResource(R.layout.item_filter_dropdown)
        spinner.adapter = adapter

        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                lifecycleScope.launchWhenStarted {
                    when (position) {
                        0 -> { viewModel.overall();    (view as TextView).setTextColor(resources.getColor(R.color.black)) }
                        1 -> { viewModel.allIncome();  (view as TextView).setTextColor(resources.getColor(R.color.black)) }
                        2 -> { viewModel.allExpense(); (view as TextView).setTextColor(resources.getColor(R.color.black)) }
                    }
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {
                lifecycleScope.launchWhenStarted { viewModel.overall() }
            }
        }

        lifecycleScope.launchWhenStarted {
            val isChecked = viewModel.getUIMode.first()
            val uiMode = menu.findItem(R.id.action_night_mode)
            uiMode.isChecked = isChecked
            setUIMode(uiMode, isChecked)
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_night_mode -> {
                item.isChecked = !item.isChecked
                setUIMode(item, item.isChecked)
                true
            }
            R.id.action_export -> {
                csvCreateRequestLauncher.launch("expenso_${System.currentTimeMillis()}")
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun exportCSV(csvFileUri: Uri) {
        viewModel.exportTransactionsToCsv(csvFileUri)
        lifecycleScope.launchWhenCreated {
            viewModel.exportCsvState.collect { state ->
                when (state) {
                    ExportState.Empty   -> { /*do nothing*/ }
                    ExportState.Loading -> { /*do nothing*/ }
                    is ExportState.Error -> {
                        binding.root.snack(string = R.string.failed_transaction_export)
                    }
                    is ExportState.Success -> {
                        binding.root.snack(string = R.string.success_transaction_export) {
                            action(text = R.string.text_open) {
                                previewCsvRequestLauncher.launch(state.fileUri)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun isStoragePermissionGranted(): Boolean =
        isStorageReadPermissionGranted() && isStorageWritePermissionGranted()

    private fun isStorageWritePermissionGranted(): Boolean = ContextCompat.checkSelfPermission(
        requireContext(), Manifest.permission.WRITE_EXTERNAL_STORAGE
    ) == PackageManager.PERMISSION_GRANTED || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    private fun isStorageReadPermissionGranted(): Boolean = ContextCompat.checkSelfPermission(
        requireContext(), Manifest.permission.READ_EXTERNAL_STORAGE
    ) == PackageManager.PERMISSION_GRANTED

    private fun setUIMode(item: MenuItem, isChecked: Boolean) {
        if (isChecked) { viewModel.setDarkMode(true);  item.setIcon(R.drawable.ic_night) }
        else           { viewModel.setDarkMode(false); item.setIcon(R.drawable.ic_day)   }
    }
}
