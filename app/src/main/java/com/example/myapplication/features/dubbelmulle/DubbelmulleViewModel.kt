package com.example.myapplication.features.dubbelmulle

import androidx.lifecycle.ViewModel
import com.example.myapplication.data.models.*
import com.example.myapplication.features.mulle_game.MulleGameViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs

// Detta är nu den rena, flexibla huvud-motorn för alla Mulle-spel.
open class DubbelmulleViewModel : ViewModel(), MulleGameViewModel {

    private val _gameState = MutableStateFlow(GameState())
    override val gameState: StateFlow<GameState> = _gameState.asStateFlow()
    protected var deck = Deck()
    private var numGives = 0

    init {
        startNewGame()
    }

    // --- Game Setup & Flow ---
    open fun getNumberOfGives(): Int = 4
    open fun createPlayers(): List<Player> {
        return listOf(
            Player(id = 1, teamId = 1), Player(id = 2, teamId = 2),
            Player(id = 3, teamId = 1), Player(id = 4, teamId = 2)
        )
    }

    private fun startNewGame() {
        numGives = 0
        startNewRound()
    }

    private fun startNewRound() {
        numGives++
        deck = Deck()
        deck.shuffle()
        val players = createPlayers()
        _gameState.value = GameState(
            players = players,
            playerHands = players.associateWith { deck.deal(4) },
            table = deck.deal(8),
            currentTurn = players.first()
        )
    }

    private fun endOfRound() {
        val state = _gameState.value
        val lastTaker = state.lastTaker ?: state.players.first()

        val finalTrick = state.table + state.builds.flatMap { it.cards }
        val newTricks = state.collectedTricks.toMutableMap().apply {
            val currentTricks = this[lastTaker.teamId] ?: emptyList()
            this[lastTaker.teamId] = currentTricks + finalTrick
        }

        val team1OstenPoints = newTricks[1]?.sumOf { it.points } ?: 0
        val team2OstenPoints = newTricks[2]?.sumOf { it.points } ?: 0
        val ostenDifference = abs(team1OstenPoints - team2OstenPoints)
        val ostenWinner = if (team1OstenPoints > team2OstenPoints) 1 else 2

        val team1FinalScore = (state.roundScores[1] ?: 0) + if (ostenWinner == 1) ostenDifference else 0
        val team2FinalScore = (state.roundScores[2] ?: 0) + if (ostenWinner == 2) ostenDifference else 0

        _gameState.update { it.copy(table = emptyList(), builds = emptyList(), roundScores = mapOf(1 to team1FinalScore, 2 to team2FinalScore)) }

        if (numGives < getNumberOfGives()) {
            startNewRound()
        } else {
            // Game Over
        }
    }

    private fun nextTurn(player: Player) {
        if (_gameState.value.playerHands.values.all { it.isEmpty() }) {
            if (deck.isEmpty()) {
                endOfRound()
                return
            } else {
                dealNextHand()
            }
        }
        val players = _gameState.value.players
        val nextPlayer = players[(players.indexOf(player) + 1) % players.size]
        _gameState.update { it.copy(currentTurn = nextPlayer, selection = SelectionState()) }
    }
    
    private fun dealNextHand() {
        val currentHands = _gameState.value.playerHands.mapValues { it.value + deck.deal(4) }
        _gameState.update { it.copy(playerHands = currentHands)}
    }

    // --- Player Actions (Implementing the contract) ---
    override fun onHandCardSelected(card: Card) = _gameState.update { it.copy(selection = SelectionState(handCard = card)) }
    override fun onTableCardSelected(card: Card) {
        val selection = _gameState.value.selection
        val newTableSelection = if (selection.tableCards.contains(card)) selection.tableCards - card else selection.tableCards + card
        _gameState.update { it.copy(selection = it.selection.copy(tableCards = newTableSelection)) }
    }
    override fun onBuildSelected(build: Build) {
        val selection = _gameState.value.selection
        val newBuildSelection = if (selection.builds.contains(build)) selection.builds - build else selection.builds + build
        _gameState.update { it.copy(selection = it.selection.copy(builds = newBuildSelection)) }
    }
    override fun onClearSelection() = _gameState.update { it.copy(selection = SelectionState()) }

    override fun onPlayAction() {
        val selection = _gameState.value.selection
        val handCard = selection.handCard ?: return
        val player = _gameState.value.currentTurn ?: return

        if (tryTake(player, handCard, selection)) return
        if (tryBuild(player, handCard, selection)) return
        placeCardOnTable(player, handCard)
    }

    private fun tryTake(player: Player, handCard: Card, selection: SelectionState): Boolean {
        if (selection.tableCards.isEmpty() && selection.builds.isEmpty()) return false

        val handCardValue = handCard.getValue(inHand = true)
        val selectedValue = selection.tableCards.sumOf { it.getValue(false) } + selection.builds.sumOf { it.value }

        if (selectedValue != handCardValue) return false

        val trick = selection.tableCards.toMutableList() + selection.builds.flatMap { it.cards } + handCard

        val newHand = _gameState.value.playerHands[player]!! - handCard
        val newHands = _gameState.value.playerHands.toMutableMap().apply { this[player] = newHand }
        val newTable = _gameState.value.table - selection.tableCards
        val newBuilds = _gameState.value.builds - selection.builds

        val isMulle = selection.tableCards.size == 1 && selection.builds.isEmpty() && selection.tableCards.first().let { it.rank == handCard.rank && it.suit == handCard.suit }
        val points = if (isMulle) handCard.getValue(false) else 0
        val isTabbe = newTable.isEmpty() && newBuilds.isEmpty()
        val tabbePoints = if (isTabbe) 1 else 0

        val teamId = player.teamId
        val newScores = _gameState.value.roundScores.toMutableMap().apply { this[teamId] = (this[teamId] ?: 0) + points + tabbePoints }
        val newTricks = _gameState.value.collectedTricks.toMutableMap().apply {
            val currentTricks = this[teamId] ?: emptyList()
            this[teamId] = currentTricks + trick
        }

        _gameState.update { it.copy(playerHands = newHands, table = newTable, builds = newBuilds, collectedTricks = newTricks, roundScores = newScores, lastTaker = player, selection = SelectionState()) }
        nextTurn(player)
        return true
    }

    private fun tryBuild(player: Player, handCard: Card, selection: SelectionState): Boolean {
        if (selection.tableCards.isEmpty() || selection.builds.isNotEmpty()) return false

        val buildValue = selection.tableCards.sumOf { it.getValue(false) } + handCard.getValue(false)
        val buildCards = selection.tableCards.toList() + handCard

        val remainingTable = _gameState.value.table - selection.tableCards
        val hasDouble = findSumCombinations(remainingTable, buildValue).isNotEmpty()

        val newBuild = Build(cards = buildCards, value = buildValue, isLocked = hasDouble)

        val newHand = _gameState.value.playerHands[player]!! - handCard
        val newHands = _gameState.value.playerHands.toMutableMap().apply { this[player] = newHand }
        val newTable = _gameState.value.table - selection.tableCards

        _gameState.update { it.copy(playerHands = newHands, table = newTable, builds = it.builds + newBuild) }
        nextTurn(player)
        return true
    }

    private fun placeCardOnTable(player: Player, handCard: Card) {
        val newHand = _gameState.value.playerHands[player]!! - handCard
        val newHands = _gameState.value.playerHands.toMutableMap().apply { this[player] = newHand }
        _gameState.update { it.copy(playerHands = newHands, table = it.table + handCard) }
        nextTurn(player)
    }
    
    private fun findSumCombinations(cards: List<Card>, target: Int): List<List<Card>> {
        val result = mutableListOf<List<Card>>()
        fun find(index: Int, currentSum: Int, currentList: MutableList<Card>) {
            if (currentSum == target) { result.add(ArrayList(currentList)); return }
            if (currentSum > target || index >= cards.size) return
            currentList.add(cards[index])
            find(index + 1, currentSum + cards[index].getValue(false), currentList)
            currentList.removeAt(currentList.size - 1)
            find(index + 1, currentSum, currentList)
        }
        find(0, 0, mutableListOf())
        return result.distinctBy { it.toSet() }
    }
}
